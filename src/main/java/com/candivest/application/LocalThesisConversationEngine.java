package com.candivest.application;

import com.candivest.application.OpportunityScannerService.RadarCandidate;
import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AiChatResponse;
import com.candivest.domain.model.AssetDetailResponse;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.domain.model.Verdict;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

// Motor conversacional local com memoria multi-turno: mantem contexto da conversa, sugere novas opcoes sem repetir e responde de forma natural quando GEMINI_API_KEY nao esta configurada.
@Service
public class LocalThesisConversationEngine {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final String ENGINE_LABEL = "Motor Conversacional Local (Tese Java)";
    private static final Pattern TICKER_REGEX = Pattern.compile("\\b([A-Z]{4}(?:3|4|5|6|11))\\b");
    private static final Pattern NTNB_REGEX = Pattern.compile("(?i)(?:ntn-?b|juro\\s*real|ipca\\+?|cair\\s*para|subir\\s*para|taxa\\s*para)[^0-9]{0,20}(\\d{1,2}(?:[.,]\\d{1,2})?)\\s*%");
    private static final Pattern NTNB_EXPLICIT = Pattern.compile("(?i)(?:ntn-?b|juro\\s*real|ipca\\+?)[^0-9]{0,20}(\\d{1,2}(?:[.,]\\d{1,2})?)\\s*%?");
    private static final Pattern APORTE_REGEX = Pattern.compile("(?i)(?:aport[a-z]*|invest[a-z]*|coloc[a-z]*|com|r\\$)\\s*(?:de\\s*)?(?:r\\$\\s*)?(\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?|\\d{3,7}(?:,\\d{1,2})?)");

    private final PortfolioService portfolioService;
    private final OpportunityScannerService scannerService;
    private final ThesisConfig thesisConfig;

    private final Map<String, SessionMemory> sessions = new ConcurrentHashMap<>();

    public LocalThesisConversationEngine(
            PortfolioService portfolioService,
            OpportunityScannerService scannerService,
            ThesisConfig thesisConfig
    ) {
        this.portfolioService = portfolioService;
        this.scannerService = scannerService;
        this.thesisConfig = thesisConfig;
    }

    private enum Intent {
        NONE, OPTIONS, TICKER_ANALYSIS, COMPARE, SIMULATION, PORTFOLIO_TOPIC
    }

    private static final class SessionMemory {
        Intent lastIntent = Intent.NONE;
        List<String> lastTickers = new ArrayList<>();
        final Set<String> shownOptionTickers = new LinkedHashSet<>();
        String lastClassFilter = "ALL"; // ALL | ACAO | FII
        boolean lastOutsideOnly = false;
        Double lastSimNtnb = null;
        Double lastSimAporte = null;
        int turnCount = 0;
        String lastAnswer = "";
        final List<String> recentTurns = new ArrayList<>();
    }

    public String getRecentHistoryContext(String sessionId) {
        SessionMemory mem = sessions.get(normalizeSessionId(sessionId));
        if (mem == null || mem.recentTurns.isEmpty()) {
            return "";
        }
        int start = Math.max(0, mem.recentTurns.size() - 6);
        return String.join("\n", mem.recentTurns.subList(start, mem.recentTurns.size()));
    }

    public void recordTurn(String sessionId, String userQ, String botReply) {
        SessionMemory mem = sessions.computeIfAbsent(normalizeSessionId(sessionId), k -> new SessionMemory());
        synchronized (mem) {
            mem.recentTurns.add("Usuario: " + userQ);
            mem.recentTurns.add("Assistente: " + (botReply.length() > 360 ? botReply.substring(0, 360) + "..." : botReply));
            if (mem.recentTurns.size() > 12) {
                mem.recentTurns.subList(0, mem.recentTurns.size() - 12).clear();
            }
        }
    }

    public AiChatResponse reply(String rawQuestion, String activeTicker, String sessionId) {
        SessionMemory mem = sessions.computeIfAbsent(normalizeSessionId(sessionId), k -> new SessionMemory());
        synchronized (mem) {
            mem.turnCount++;
            String qNorm = normalize(rawQuestion);

            // 1. Saudacoes e conversa inicial leve
            if (isPureGreeting(qNorm)) {
                PortfolioSummary p = portfolioService.getConsolidatedPortfolio(null);
                long buyCount = p.assets().stream().filter(a -> a.evaluation().verdict() == Verdict.COMPRAR).count();
                String text = String.format(PT_BR,
                        "Fala! Estou olhando sua carteira e o radar da B3 aqui. Hoje voce tem **%d ativos liberados para compra** na carteira e a NTN-B longa de referencia esta em **%.2f%%**.\n\nPode perguntar do seu jeito: pedir opcoes de acoes ou FIIs (da carteira ou de fora), comparar ativos, entender por que algum papel foi bloqueado ou simular mudancas de juros e aporte.",
                        buyCount, p.ntnbRealRatePct());
                return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, text, "CARTEIRA", List.of("get_portfolio_thesis_overview"), rawQuestion);
            }

            // 2. Simulacao de cenario ("E se a NTN-B cair para 6,5% e eu aportar R$ 1.500?" ou follow-up "e com R$ 2.500?")
            Double simNtnb = extractDouble(NTNB_EXPLICIT, rawQuestion);
            if (simNtnb == null && mem.lastIntent == Intent.SIMULATION) {
                simNtnb = extractDouble(NTNB_REGEX, rawQuestion);
            }
            Double simAporte = extractDouble(APORTE_REGEX, rawQuestion);
            boolean hasSimTrigger = qNorm.contains("e se") || qNorm.contains("simul") || qNorm.contains("cenario")
                    || simNtnb != null
                    || (mem.lastIntent == Intent.SIMULATION && simAporte != null)
                    || (simAporte != null && Math.abs(simAporte - thesisConfig.macro().aporteMensalPadrao()) > 1);

            if (hasSimTrigger && (simNtnb != null || simAporte != null)) {
                Double effectiveNtnb = simNtnb != null ? simNtnb : mem.lastSimNtnb;
                Double effectiveAporte = simAporte != null ? simAporte : mem.lastSimAporte;
                mem.lastSimNtnb = effectiveNtnb;
                mem.lastSimAporte = effectiveAporte;

                BigDecimal aporteBd = effectiveAporte != null ? BigDecimal.valueOf(effectiveAporte) : null;
                PortfolioSummary sim = portfolioService.simulateScenario(effectiveNtnb, aporteBd, null);

                String lines = sim.assets().stream()
                        .map(a -> String.format(PT_BR, "• **%s** → **%s** (Teto R$ %.2f | Nota %d) · Aporte: **R$ %.2f**",
                                a.ticker(), a.evaluation().verdict(), a.evaluation().applicableCeiling().doubleValue(),
                                a.evaluation().candivestScore(), a.suggestedContribution().doubleValue()))
                        .collect(Collectors.joining("\n"));

                String answer = String.format(PT_BR,
                        "Rodei essa simulacao no motor Java considerando **NTN-B real em %.2f%%** e **aporte de R$ %.2f**:\n\n%s\n\nSe quiser testar outro valor (ex: *\"e se a NTN-B cair para 5,8%%?\"* ou *\"e aportando R$ 2.500?\"*), e so mandar que eu recalculo na hora.",
                        sim.ntnbRealRatePct(), sim.plannedContribution().doubleValue(), lines);
                return finalizeReply(sessionId, mem, Intent.SIMULATION, answer, "SIMULACAO", List.of("simulate_thesis_scenario"), rawQuestion);
            }

            // 3. Tickers explicitamente citados na frase
            List<String> explicitTickers = extractTickers(rawQuestion);
            if (explicitTickers.size() >= 2) {
                mem.lastTickers = new ArrayList<>(explicitTickers);
                return answerComparison(sessionId, mem, explicitTickers, qNorm, rawQuestion);
            }
            if (explicitTickers.size() == 1 && !isAskingForOtherOptions(qNorm)) {
                String t = explicitTickers.get(0);
                mem.lastTickers = new ArrayList<>(List.of(t));
                return answerSingleAsset(sessionId, mem, t, qNorm, rawQuestion);
            }

            // 4. Pedido de OUTRAS opcoes / MAIS alternativas ("me da outras opces", "tem mais?", "fora essas", "outras acoes")
            if (isAskingForOtherOptions(qNorm) || (mem.lastIntent == Intent.OPTIONS && isOptionRefinementFollowUp(qNorm))) {
                if (!explicitTickers.isEmpty()) {
                    mem.shownOptionTickers.addAll(explicitTickers);
                }
                return answerMoreOptions(sessionId, mem, qNorm, rawQuestion);
            }

            // 5. Pedido inicial de recomendacoes / onde investir / o que esta bom para comprar hoje
            if (isAskingForRecommendations(qNorm)) {
                return answerInitialRecommendations(sessionId, mem, qNorm, rawQuestion);
            }

            // 6. Follow-up sobre os ativos recem-comentados ("qual delas e melhor?", "fala mais da primeira", "por que?", "qual o risco?")
            List<String> contextTickers = resolveFollowUpTickers(qNorm, mem.lastTickers, activeTicker);
            if (!contextTickers.isEmpty() && isAssetFollowUpQuestion(qNorm)) {
                if (contextTickers.size() >= 2) {
                    return answerComparison(sessionId, mem, contextTickers, qNorm, rawQuestion);
                }
                return answerSingleAsset(sessionId, mem, contextTickers.get(0), qNorm, rawQuestion);
            }

            // 7. Se o usuario esta com um ativo aberto na tela e faz uma pergunta aberta sobre ele
            if (activeTicker != null && !isExplicitPortfolioWideQuestion(qNorm)) {
                mem.lastTickers = new ArrayList<>(List.of(activeTicker));
                return answerSingleAsset(sessionId, mem, activeTicker, qNorm, rawQuestion);
            }

            // 8. Perguntas sobre a carteira, bloqueios, vendas, dividendos, HHI, impostos ou conversa aberta (sem repetir Parecer chumbado!)
            return answerPortfolioOrOpenConversation(sessionId, mem, qNorm, rawQuestion);
        }
    }

    private AiChatResponse answerInitialRecommendations(String sessionId, SessionMemory mem, String qNorm, String rawQuestion) {
        String classFilter = detectClassFilter(qNorm, "ALL");
        boolean outsideOnly = qNorm.contains("fora da carteira") || qNorm.contains("nao tenho") || qNorm.contains("novos ativos");
        mem.lastClassFilter = classFilter;
        mem.lastOutsideOnly = outsideOnly;

        List<RadarCandidate> radar = filterRadar(scannerService.scanFullRadar(), classFilter, outsideOnly, Set.of());
        List<RadarCandidate> buys = radar.stream().filter(c -> c.verdict() == Verdict.COMPRAR).limit(3).toList();

        List<String> chosenTickers = new ArrayList<>();
        StringBuilder sb = new StringBuilder();

        if (!buys.isEmpty()) {
            String scopeLabel = "ACAO".equals(classFilter) ? "acoes" : ("FII".equals(classFilter) ? "FIIs" : "ativos");
            sb.append("Olhando as cotacoes de agora sob a sua tese, estes sao os **")
              .append(scopeLabel)
              .append(" aprovados na janela de compra** neste momento:\n\n");
            for (RadarCandidate c : buys) {
                chosenTickers.add(c.ticker());
                sb.append(formatCandidateBullet(c)).append("\n");
            }

            // Se pediu geral e so vieram FIIs em COMPRAR, ja menciona proativamente a acao mais proxima para enriquecer a conversa
            if ("ALL".equals(classFilter) && buys.stream().allMatch(c -> c.assetType().isFii())) {
                radar.stream()
                        .filter(c -> !c.assetType().isFii() && c.verdict() == Verdict.AGUARDAR)
                        .findFirst()
                        .ifPresent(topStock -> sb.append(String.format(PT_BR,
                                "\nJa entre as **acoes**, nenhuma abriu margem completa neste minuto — a mais bem posicionada na fila de espera e **%s** (R$ %.2f vs teto R$ %.2f, nota %d/100).\n",
                                topStock.ticker(), topStock.livePrice().doubleValue(),
                                topStock.applicableCeiling().doubleValue(), topStock.candivestScore())));
            }
        } else {
            List<RadarCandidate> waitlist = radar.stream()
                    .filter(c -> c.verdict() == Verdict.AGUARDAR)
                    .limit(3)
                    .toList();
            String label = "ACAO".equals(classFilter) ? "acoes" : ("FII".equals(classFilter) ? "FIIs" : "ativos");
            sb.append("Neste exato minuto nao ha **").append(label)
              .append("** batendo todos os requisitos de **COMPRAR** ao mesmo tempo, entao a disciplina da tese pede paciencia. Os mais proximos de entrar no preco-teto no radar agora sao:\n\n");
            for (RadarCandidate c : waitlist) {
                chosenTickers.add(c.ticker());
                sb.append(formatCandidateBullet(c)).append("\n");
            }
        }

        sb.append("\nSe quiser, me peca **\"me da outras opcoes\"** (ou **\"quero so acoes\"** / **\"fora da minha carteira\"**) que eu trago novos papeis do radar B3 sem repetir esses.");

        mem.shownOptionTickers.addAll(chosenTickers);
        mem.lastTickers = chosenTickers;
        return finalizeReply(sessionId, mem, Intent.OPTIONS, sb.toString(), "RADAR B3", List.of("explore_b3_alternatives"), rawQuestion);
    }

    private AiChatResponse answerMoreOptions(String sessionId, SessionMemory mem, String qNorm, String rawQuestion) {
        String requestedClass = detectClassFilter(qNorm, mem.lastClassFilter);
        boolean outsideOnly = mem.lastOutsideOnly
                || qNorm.contains("fora da carteira")
                || qNorm.contains("nao tenho")
                || qNorm.contains("fora essas");

        mem.lastClassFilter = requestedClass;
        mem.lastOutsideOnly = outsideOnly;

        List<RadarCandidate> fullRadar = scannerService.scanFullRadar();
        // Se o usuario ainda nao tinha recebido recomendacoes antes, exclui pelo menos os 2 FIIs padrao da carteira se ele pedir "outras opcoes"
        if (mem.shownOptionTickers.isEmpty()) {
            fullRadar.stream()
                    .filter(RadarCandidate::inPortfolio)
                    .filter(c -> c.verdict() == Verdict.COMPRAR)
                    .map(RadarCandidate::ticker)
                    .forEach(mem.shownOptionTickers::add);
        }

        List<RadarCandidate> unseen = filterRadar(fullRadar, requestedClass, outsideOnly, mem.shownOptionTickers)
                .stream()
                .filter(c -> c.verdict() != Verdict.EVITAR)
                .toList();

        boolean cycled = false;
        if (unseen.isEmpty()) {
            cycled = true;
            mem.shownOptionTickers.clear();
            unseen = filterRadar(fullRadar, requestedClass, false, Set.of())
                    .stream()
                    .filter(c -> c.verdict() != Verdict.EVITAR)
                    .toList();
        }

        List<RadarCandidate> nextBatch = unseen.stream().limit(3).toList();
        if (nextBatch.isEmpty()) {
            String msg = "No momento ja cobrimos os ativos validos do radar local. Digite qualquer codigo da B3 (como `ABCB4`, `PSSA3`, `VALE3` ou `ALUP11`) que eu busco os dados e rodo a sua tese na hora.";
            return finalizeReply(sessionId, mem, Intent.OPTIONS, msg, "RADAR B3", List.of("explore_b3_alternatives"), rawQuestion);
        }

        List<RadarCandidate> newBuys = nextBatch.stream().filter(c -> c.verdict() == Verdict.COMPRAR).toList();
        List<RadarCandidate> newWatch = nextBatch.stream().filter(c -> c.verdict() != Verdict.COMPRAR).toList();

        StringBuilder sb = new StringBuilder();
        if (cycled) {
            sb.append("Ja passamos por todas as alternativas mapeadas desse grupo no radar, entao abri uma nova rodada comparando os melhores colocados:\n\n");
        } else if (!newBuys.isEmpty() && newWatch.isEmpty()) {
            sb.append("Claro! Saindo das anteriores, encontrei estas **novas opcoes aprovadas em COMPRAR** agora na B3:\n\n");
        } else if (!newBuys.isEmpty()) {
            sb.append("Indo alem das que ja vimos, separei mais alternativas do radar B3 (incluindo quem ja esta em compra e quem esta quase no preco-teto):\n\n");
        } else {
            String label = "ACAO".equals(requestedClass) ? "acoes" : ("FII".equals(requestedClass) ? "FIIs" : "alternativas");
            sb.append("Saindo daquelas anteriores, estas sao as proximas **").append(label)
              .append("** mais fortes do radar pela sua tese (boas para acompanhar ate encostarem no preco-teto):\n\n");
        }

        List<String> batchTickers = new ArrayList<>();
        for (RadarCandidate c : nextBatch) {
            batchTickers.add(c.ticker());
            sb.append(formatCandidateBullet(c)).append("\n");
        }

        sb.append("\nQuer que eu **compare essas ").append(batchTickers.size())
          .append("**, aprofunde nos riscos de alguma delas ou puxe **mais uma leva** do radar?");

        mem.shownOptionTickers.addAll(batchTickers);
        mem.lastTickers = batchTickers;
        return finalizeReply(sessionId, mem, Intent.OPTIONS, sb.toString(), String.join(", ", batchTickers), List.of("explore_b3_alternatives"), rawQuestion);
    }

    private String formatCandidateBullet(RadarCandidate c) {
        String walletTag = c.inPortfolio() ? "ja na carteira" : "fora da carteira";
        if (c.assetType().isFii()) {
            return String.format(PT_BR,
                    "• **%s** (%s · %s) → **%s** (Nota **%d/100**): cotado a **R$ %.2f** com teto em **R$ %.2f** | P/VP **%.2fx**, DY **%.2f%%** (spread **%+.2f p.p.** vs NTN-B).",
                    c.ticker(), c.sector(), walletTag, c.verdict(), c.candivestScore(),
                    c.livePrice().doubleValue(), c.applicableCeiling().doubleValue(),
                    c.pvpRatio().doubleValue(), c.dividendYieldPct().doubleValue(), c.spreadOverNtnbPp().doubleValue());
        }
        return String.format(PT_BR,
                "• **%s** (%s · %s) → **%s** (Nota **%d/100**): cotada a **R$ %.2f** com preco-teto em **R$ %.2f** (margem **%+.1f%%**) | DY 12m **%.2f%%**.",
                c.ticker(), c.sector(), walletTag, c.verdict(), c.candivestScore(),
                c.livePrice().doubleValue(), c.applicableCeiling().doubleValue(),
                c.safetyMarginPct().doubleValue(), c.dividendYieldPct().doubleValue());
    }

    private AiChatResponse answerComparison(String sessionId, SessionMemory mem, List<String> tickers, String qNorm, String rawQuestion) {
        List<AssetDetailResponse> details = tickers.stream()
                .map(portfolioService::getAssetDetail)
                .flatMap(Optional::stream)
                .toList();

        if (details.isEmpty()) {
            return finalizeReply(sessionId, mem, Intent.COMPARE,
                    "Nao consegui localizar dados desses codigos na B3 agora. Confira os tickers (ex: `BBAS3`, `ITUB4`, `HGLG11`).",
                    "B3", List.of("evaluate_b3_ticker"), rawQuestion);
        }

        Comparator<AssetDetailResponse> cmp = qNorm.contains("dividend") || qNorm.contains("paga mais") || qNorm.contains("renda")
                ? Comparator.comparing(AssetDetailResponse::dividendYield12mPct)
                : Comparator.comparingInt(a -> a.evaluation().candivestScore());

        AssetDetailResponse winner = details.stream().max(cmp).orElse(details.get(0));
        String rows = details.stream()
                .map(a -> String.format(PT_BR,
                        "• **%s** (R$ %.2f) → **%s** (**%d/100**) | Teto R$ %.2f | DY **%.2f%%** — %s",
                        a.ticker(), a.currentPrice().doubleValue(), a.evaluation().verdict(),
                        a.evaluation().candivestScore(), a.evaluation().applicableCeiling().doubleValue(),
                        a.dividendYield12mPct().doubleValue(), a.evaluation().shortSummary()))
                .collect(Collectors.joining("\n"));

        String criterion = (qNorm.contains("dividend") || qNorm.contains("paga mais"))
                ? String.format(PT_BR, "maior entrega de proventos recentes (**DY %.2f%%**)", winner.dividendYield12mPct().doubleValue())
                : String.format(PT_BR, "melhor equilibrio nos 4 pilares da tese (**%d/100**, status **%s**)",
                winner.evaluation().candivestScore(), winner.evaluation().verdict());

        String text = String.format(PT_BR,
                "Comparando lado a lado pelos criterios da sua tese:\n\n%s\n\nHoje quem leva vantagem e **%s**, pelo %s.",
                rows, winner.ticker(), criterion);

        mem.lastTickers = details.stream().map(AssetDetailResponse::ticker).collect(Collectors.toList());
        return finalizeReply(sessionId, mem, Intent.COMPARE, text, String.join(" vs ", mem.lastTickers), List.of("evaluate_b3_ticker"), rawQuestion);
    }

    private AiChatResponse answerSingleAsset(String sessionId, SessionMemory mem, String ticker, String qNorm, String rawQuestion) {
        Optional<AssetDetailResponse> opt = portfolioService.getAssetDetail(ticker);
        if (opt.isEmpty()) {
            return finalizeReply(sessionId, mem, Intent.TICKER_ANALYSIS,
                    "Procurei **" + ticker + "** na B3, mas nao encontrei cotacao valida. Se quiser, teste outro codigo (ex: `ITUB4`, `BBSE3`, `SAPR11`, `XPML11`).",
                    ticker, List.of("evaluate_b3_ticker"), rawQuestion);
        }

        AssetDetailResponse a = opt.get();
        var ev = a.evaluation();
        String text;

        if (qNorm.contains("risco") || qNorm.contains("divida") || qNorm.contains("bloque") || qNorm.contains("perigo") || qNorm.contains("problema") || qNorm.contains("munger")) {
            String rfNote = "";
            if (a.qualitativeRedFlags() != null) {
                var rf = a.qualitativeRedFlags();
                rfNote = String.format(PT_BR, "\nAlems disso, a auditoria de PDF marcou probabilidades: Credito **%.0f%%**, Regulatorio **%.0f%%**, Diluicao **%.0f%%**.",
                        rf.creditOrTenantRisk().noulProbability() * 100,
                        rf.regulatoryOrProvisionRisk().noulProbability() * 100,
                        rf.dilutionOrNonRecurringDy().noulProbability() * 100);
            }
            text = String.format(PT_BR,
                    "Olhando os riscos de **%s** pela Inversao de Munger: o filtro de seguranca ficou **%s** (%s).\n\nPonto principal de atencao: %s%s",
                    a.ticker(), ev.rules().get(0).status(), ev.rules().get(0).explanation(), a.risks(), rfNote);
        } else if (qNorm.contains("teto") || qNorm.contains("preco") || qNorm.contains("caro") || qNorm.contains("barat") || qNorm.contains("margem") || qNorm.contains("bazin") || qNorm.contains("graham")) {
            if (a.assetType().isFii()) {
                text = String.format(PT_BR,
                        "**%s** esta negociando a **R$ %.2f** (P/VP de **%.2fx**). Pela sua regra de FIIs (limite de P/VP + spread minimo sobre a NTN-B de %.2f%%), o preco-teto justo hoje e **R$ %.2f**, entregando spread de **%+.2f p.p.** → veredito **%s** (%d/100).",
                        a.ticker(), a.currentPrice().doubleValue(), ev.pvpRatio().doubleValue(),
                        thesisConfig.macro().ntnbReal() * 100, ev.applicableCeiling().doubleValue(),
                        ev.spreadOverNtnbPp().doubleValue(), ev.verdict(), ev.candivestScore());
            } else {
                text = String.format(PT_BR,
                        "Em **%s** (cotada a **R$ %.2f**), a Regra Dual aponta:\n• Teto Bazin 6%%: **R$ %.2f**\n• Teto Ref. NTN-B (%.2f%%): **R$ %.2f**\n• Numero de Graham: **R$ %.2f**\n\nAdotando o teto conservador de **R$ %.2f**, a margem atual e de **%+.1f%%** → **%s** (nota **%d/100**).",
                        a.ticker(), a.currentPrice().doubleValue(), ev.bazin6Ceiling().doubleValue(),
                        thesisConfig.macro().ntnbReal() * 100, ev.ntnbCeiling().doubleValue(),
                        ev.grahamNumber().doubleValue(), ev.applicableCeiling().doubleValue(),
                        ev.safetyMarginPct().doubleValue(), ev.verdict(), ev.candivestScore());
            }
        } else if (qNorm.contains("dividend") || qNorm.contains("provent") || qNorm.contains("paga") || qNorm.contains("yoc") || qNorm.contains("renda")) {
            String yocPart = a.inPortfolio()
                    ? String.format(PT_BR, " Como seu preco medio nela e **R$ %.2f**, seu Yield on Cost pessoal esta em **%.2f%%**.",
                    a.averagePrice().doubleValue(), a.yieldOnCostPct().doubleValue())
                    : "";
            text = String.format(PT_BR,
                    "Sobre dividendos de **%s**: nos ultimos 12 meses ela entregou **%.2f%% de DY** (%d pagamentos registrados, payout de %.0f%%). %s%s",
                    a.ticker(), a.dividendYield12mPct().doubleValue(), a.dividendHistory().size(),
                    a.payoutRatioPct().doubleValue(), ev.rules().get(3).explanation(), yocPart);
        } else if (qNorm.contains("vender") || qNorm.contains("vendo") || qNorm.contains("desfazer") || qNorm.contains("sair")) {
            text = String.format(PT_BR,
                    "Pela filosofia da sua tese Candivest, **evitamos girar carteira vendendo a toa** (para nao pagar imposto nem perder cotas). Em **%s** (status **%s**, nota %d/100), %s",
                    a.ticker(), ev.verdict(), ev.candivestScore(),
                    ev.verdict() == Verdict.EVITAR
                            ? "ela fica bloqueada para novos aportes ate desalavancar (" + ev.rules().get(0).measuredValue() + "), e voce so vende se concluir que houve perda permanente de fundamentos."
                            : "a disciplina e simplesmente manter as cotas que ja geram renda e direcionar o dinheiro novo do mes para quem estiver em COMPRAR.");
        } else {
            text = String.format(PT_BR,
                    "Analisando **%s (%s)** agora a **R$ %.2f**: ela recebe veredito **%s** (nota **%d/100**, teto **R$ %.2f**).\n\n%s\n• **Ponto forte:** %s\n• **Atencao:** %s",
                    a.ticker(), a.name(), a.currentPrice().doubleValue(), ev.verdict(),
                    ev.candivestScore(), ev.applicableCeiling().doubleValue(),
                    ev.decisionMessage(), a.catalysts(), a.risks());
        }

        return finalizeReply(sessionId, mem, Intent.TICKER_ANALYSIS, text, a.ticker(), List.of("evaluate_b3_ticker"), rawQuestion);
    }

    private AiChatResponse answerPortfolioOrOpenConversation(String sessionId, SessionMemory mem, String qNorm, String rawQuestion) {
        PortfolioSummary p = portfolioService.getConsolidatedPortfolio(null);

        if (qNorm.contains("vender") || qNorm.contains("evitar") || qNorm.contains("bloquead") || qNorm.contains("ruim") || qNorm.contains("problema")) {
            List<AssetReport> blockedOrExpensive = p.assets().stream()
                    .filter(a -> a.evaluation().verdict() == Verdict.EVITAR || a.evaluation().verdict() == Verdict.CARO)
                    .toList();
            String items = blockedOrExpensive.stream()
                    .map(a -> String.format(PT_BR, "• **%s** (**%s**): %s", a.ticker(), a.evaluation().verdict(), a.evaluation().shortSummary()))
                    .collect(Collectors.joining("\n"));
            String text = "Hoje os pontos que travam aporte na sua carteira sao:\n\n" + items
                    + "\n\nNa sua tese o rebalanceamento e feito **sem vendas**: voce apenas congela novos aportes nesses papeis e direciona o caixa novo para diluir o peso deles naturalmente.";
            mem.lastTickers = blockedOrExpensive.stream().map(AssetReport::ticker).toList();
            return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, text, "CARTEIRA", List.of("get_portfolio_thesis_overview"), rawQuestion);
        }

        if (qNorm.contains("selic") || qNorm.contains("ntn") || qNorm.contains("regra dual") || qNorm.contains("bazin")) {
            String text = String.format(PT_BR,
                    "A sua tese usa a **Regra Dual** em vez da Selic nominal (%.2f%%): como boas empresas repassam inflacao no longo prazo, comparamos o dividendo com o piso classico de **6%% do Bazin** e com o juro real da **NTN-B longa (%.2f%%)** (exigindo mais **%.1f p.p.** de premio nos FIIs).",
                    p.selicNominalPct(), p.ntnbRealRatePct(), thesisConfig.fiis().spreadNtnbMinimo() * 100);
            return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, text, "TESE", List.of("get_portfolio_thesis_overview"), rawQuestion);
        }

        if (qNorm.contains("hhi") || qNorm.contains("concentra") || qNorm.contains("diversifica") || qNorm.contains("peso")) {
            String alerts = p.concentrationAlerts().isEmpty()
                    ? "Nenhum ativo ou setor estourou os tetos de 15% e 30%."
                    : String.join(" ", p.concentrationAlerts());
            String text = String.format(PT_BR,
                    "Em diversificacao, seu indice **HHI esta em %s** (equivalente a **%s ativos de peso igual**, sendo **%.1f%% em Acoes** e **%.1f%% em FIIs**).\n\n%s",
                    p.hhiConcentration(), p.effectiveAssetCount(),
                    p.allocationByClassPct().getOrDefault("Acoes", BigDecimal.ZERO).doubleValue(),
                    p.allocationByClassPct().getOrDefault("FIIs", BigDecimal.ZERO).doubleValue(),
                    alerts);
            return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, text, "CARTEIRA", List.of("get_portfolio_thesis_overview"), rawQuestion);
        }

        if (qNorm.contains("imposto") || qNorm.contains("ir") || qNorm.contains("darf") || qNorm.contains("preco medio") || qNorm.contains("pm")) {
            String text = "No calculo fiscal do Candivest (Receita Federal): **compras** somam taxas ao custo total, **vendas** nao mudam o preco medio e **desdobramentos** ajustam so a quantidade. Acoes em swing trade tem isencao ate R$ 20 mil vendidos no mes (15% acima disso), enquanto ganho de capital na venda de FIIs paga 20% sem faixa de isencao (DARF 6015).";
            return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, text, "FISCAL", List.of("get_portfolio_thesis_overview"), rawQuestion);
        }

        if (qNorm.contains("renda") || qNorm.contains("dividend") || qNorm.contains("provent") || qNorm.contains("quanto recebo")) {
            String text = String.format(PT_BR,
                    "Sua carteira atual gera uma renda passiva estimada de **R$ %.2f/mes** (**R$ %.2f/ano**), o que da um **Dividend Yield medio de %.2f%%** sobre o patrimonio atual — acima da referencia real da NTN-B (%.2f%%).",
                    p.estimatedMonthlyIncome().doubleValue(), p.estimatedAnnualIncome().doubleValue(),
                    p.portfolioDividendYieldPct().doubleValue(), p.ntnbRealRatePct());
            return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, text, "RENDA", List.of("get_portfolio_thesis_overview"), rawQuestion);
        }

        if (qNorm.contains("aport") || qNorm.contains("alocar") || qNorm.contains("1000") || qNorm.contains("mes")) {
            List<AssetReport> buys = p.assets().stream().filter(a -> a.evaluation().verdict() == Verdict.COMPRAR).toList();
            String lines = buys.stream()
                    .map(a -> String.format(PT_BR, "• **%s**: **R$ %.2f** — %s", a.ticker(), a.suggestedContribution().doubleValue(), a.evaluation().shortSummary()))
                    .collect(Collectors.joining("\n"));
            mem.lastTickers = buys.stream().map(AssetReport::ticker).toList();
            mem.shownOptionTickers.addAll(mem.lastTickers);
            String text = String.format(PT_BR,
                    "Para o aporte planejado de **R$ %.2f**, o motor direciona o caixa apenas para quem esta em **COMPRAR** hoje:\n\n%s\n\nSe quiser ver **opcoes fora da sua carteira atual**, e so pedir *\"me da outras opcoes\"* ou *\"quero ver acoes\"*.",
                    p.plannedContribution().doubleValue(), lines);
            return finalizeReply(sessionId, mem, Intent.OPTIONS, text, "APORTE", List.of("get_portfolio_thesis_overview"), rawQuestion);
        }

        // Resposta aberta conversacional (nunca despeja o mesmo Parecer Executivo chumbado repetido!)
        if (!mem.lastTickers.isEmpty() && mem.turnCount % 2 == 0) {
            return answerMoreOptions(sessionId, mem, qNorm, rawQuestion);
        }

        List<AssetReport> buys = p.assets().stream().filter(a -> a.evaluation().verdict() == Verdict.COMPRAR).toList();
        List<AssetReport> waits = p.assets().stream().filter(a -> a.evaluation().verdict() == Verdict.AGUARDAR).toList();
        String buyNames = buys.stream().map(AssetReport::ticker).collect(Collectors.joining(" e "));
        String waitNames = waits.stream().map(AssetReport::ticker).collect(Collectors.joining(" e "));

        String conversationalOverview = String.format(PT_BR,
                "Olhando sua carteira de forma direta: hoje a renda estimada esta em **R$ %.2f/mes** (DY **%.2f%%**), com **%s** liberados para compra imediata e **%s** em observacao esperando margem melhor (`WEGE3` segue cara para dividendos e `TAEE11` travada por alavancagem).\n\nQuer que eu busque **outras opcoes de acoes/FIIs fora da carteira**, compare dois papeis ou simule outro valor de aporte/NTN-B?",
                p.estimatedMonthlyIncome().doubleValue(), p.portfolioDividendYieldPct().doubleValue(),
                buyNames.isBlank() ? "nenhum ativo" : buyNames,
                waitNames.isBlank() ? "nenhum ativo" : waitNames);

        return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, conversationalOverview, "CARTEIRA", List.of("get_portfolio_thesis_overview"), rawQuestion);
    }

    private AiChatResponse finalizeReply(
            String sessionId,
            SessionMemory mem,
            Intent intent,
            String bodyText,
            String contextLabel,
            List<String> tools,
            String rawUserQuestion
    ) {
        String finalBody = bodyText;
        if (finalBody.equals(mem.lastAnswer)) {
            finalBody = finalBody + "\n\n*(Dica: voce tambem pode digitar qualquer codigo da B3 — como `ITUB4`, `BBSE3`, `SAPR11` ou `XPML11` — ou conectar sua chave gratuita do Google Gemini no botao do topo deste chat para conversa aberta via IA.)*";
        }
        mem.lastIntent = intent;
        mem.lastAnswer = finalBody;
        recordTurn(sessionId, rawUserQuestion, finalBody);
        return new AiChatResponse(
                finalBody + "\n\n*(Estudo quantitativo da tese Candivest; nao e recomendacao individual.)*",
                ENGINE_LABEL,
                contextLabel,
                "",
                false,
                tools
        );
    }

    private List<RadarCandidate> filterRadar(
            List<RadarCandidate> all,
            String classFilter,
            boolean outsideOnly,
            Set<String> excludedTickers
    ) {
        return all.stream()
                .filter(c -> !excludedTickers.contains(c.ticker()))
                .filter(c -> !outsideOnly || !c.inPortfolio())
                .filter(c -> switch (classFilter) {
                    case "ACAO" -> !c.assetType().isFii();
                    case "FII" -> c.assetType().isFii();
                    default -> true;
                })
                .toList();
    }

    private static List<String> resolveFollowUpTickers(String qNorm, List<String> lastTickers, String activeTicker) {
        if (!lastTickers.isEmpty()) {
            if ((qNorm.contains("primeir") || qNorm.contains("1")) && !lastTickers.isEmpty()) {
                return List.of(lastTickers.get(0));
            }
            if ((qNorm.contains("segund") || qNorm.contains("2")) && lastTickers.size() >= 2) {
                return List.of(lastTickers.get(1));
            }
            if ((qNorm.contains("terceir") || qNorm.contains("ultim") || qNorm.contains("3")) && lastTickers.size() >= 3) {
                return List.of(lastTickers.get(lastTickers.size() - 1));
            }
            if (qNorm.contains("melhor") || qNorm.contains("compar") || qNorm.contains("entre elas")
                    || qNorm.contains("entre eles") || qNorm.contains("delas") || qNorm.contains("deles")
                    || qNorm.contains("paga mais") || qNorm.contains("duas") || qNorm.contains("dois")) {
                return lastTickers;
            }
            if (lastTickers.size() == 1) {
                return lastTickers;
            }
        }
        return activeTicker != null ? List.of(activeTicker) : lastTickers;
    }

    private static boolean isPureGreeting(String q) {
        return q.matches("^(oi+|ola+|opa+|bom dia|boa tarde|boa noite|e ai|tudo bem|como voce funciona|me ajuda)[!?.,\\s]*$");
    }

    private static boolean isAskingForOtherOptions(String q) {
        if (q.contains("outr") && (q.contains("opc") || q.contains("opce") || q.contains("ativ")
                || q.contains("aca") || q.contains("aco") || q.contains("fii") || q.contains("papel")
                || q.contains("papeis") || q.contains("sugest") || q.contains("indic") || q.contains("alternat"))) {
            return true;
        }
        return q.matches(".*\\b(me da outr|me de outr|tem mais|mais alguma|mais opco|mais opce|alem dess|fora ess|nao gostei|mostra outr|quero outr|outras|outros)\\b.*");
    }

    private static boolean isOptionRefinementFollowUp(String q) {
        return q.contains("fora da carteira") || q.contains("so acoes") || q.contains("so acao")
                || q.contains("so fii") || q.contains("e acoes") || q.contains("e fiis")
                || q.contains("tijolo") || q.contains("papel");
    }

    private static boolean isAskingForRecommendations(String q) {
        return q.contains("oportunidade") || q.contains("indica") || q.contains("suger") || q.contains("sugest")
                || q.contains("recomenda") || q.contains("boas para comprar") || q.contains("boa pra comprar")
                || q.contains("boa de comprar") || q.contains("bom pra comprar") || q.contains("o que comprar")
                || q.contains("quais comprar") || q.contains("quais acoes") || q.contains("quais fiis")
                || q.contains("onde investir") || q.contains("comprar hoje") || q.contains("comprar agora");
    }

    private static boolean isAssetFollowUpQuestion(String q) {
        return q.contains("por que") || q.contains("pq") || q.contains("explica") || q.contains("detalh")
                || q.contains("fala mais") || q.contains("primeir") || q.contains("segund") || q.contains("terceir")
                || q.contains("melhor") || q.contains("paga mais") || q.contains("compar") || q.contains("risco")
                || q.contains("teto") || q.contains("dividend") || q.contains("vale a pena") || q.contains("dela")
                || q.contains("dele");
    }

    private static boolean isExplicitPortfolioWideQuestion(String q) {
        return q.contains("carteira") || q.contains("hhi") || q.contains("diversifica") || q.contains("meus ativos");
    }

    private static String detectClassFilter(String q, String fallback) {
        boolean mentionsStock = q.contains("acao") || q.contains("acoes") || q.contains("empresa");
        boolean mentionsFii = q.contains("fii") || q.contains("fundo") || q.contains("tijolo") || q.contains("recebive");
        if (mentionsStock && !mentionsFii) return "ACAO";
        if (mentionsFii && !mentionsStock) return "FII";
        return fallback == null ? "ALL" : fallback;
    }

    private static List<String> extractTickers(String raw) {
        Set<String> found = new LinkedHashSet<>();
        Matcher m = TICKER_REGEX.matcher((raw == null ? "" : raw).toUpperCase(Locale.ROOT));
        while (m.find()) {
            found.add(m.group(1));
        }
        return new ArrayList<>(found);
    }

    private static String normalize(String text) {
        if (text == null) return "";
        String decomposed = Normalizer.normalize(text.toLowerCase(PT_BR).trim(), Normalizer.Form.NFD);
        return decomposed.replaceAll("\\p{M}", "").replaceAll("\\s+", " ");
    }

    private static String normalizeSessionId(String sessionId) {
        return (sessionId == null || sessionId.isBlank()) ? "default" : sessionId.trim();
    }

    private static Double extractDouble(Pattern pattern, String text) {
        if (text == null) return null;
        Matcher m = pattern.matcher(text);
        if (!m.find()) {
            return null;
        }
        try {
            String original = m.group(1);
            String raw;
            if (original.contains(",") && original.contains(".")) {
                raw = original.replace(".", "").replace(",", ".");
            } else if (original.contains(",")) {
                raw = original.replace(",", ".");
            } else if (original.matches("\\d{1,3}(?:\\.\\d{3})+")) {
                raw = original.replace(".", "");
            } else {
                raw = original;
            }
            return Double.parseDouble(raw);
        } catch (Exception e) {
            return null;
        }
    }
}
