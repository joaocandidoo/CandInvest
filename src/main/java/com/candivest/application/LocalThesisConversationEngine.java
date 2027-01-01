package com.candivest.application;

import com.candivest.application.OpportunityScannerService.AporteItem;
import com.candivest.application.OpportunityScannerService.AporteSugestaoResponse;
import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AiChatResponse;
import com.candivest.domain.model.AssetDetailResponse;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.NoticiaItem;
import com.candivest.domain.model.NoticiasResponse;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.domain.model.Verdict;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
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
    private static final DateTimeFormatter NEWS_DATE_FMT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneOffset.UTC);
    private static final Pattern TICKER_REGEX = Pattern.compile("\\b([A-Z]{4}(?:3|4|5|6|11))\\b");
    private static final Pattern ISO_DATE_REGEX = Pattern.compile("\\b(20\\d{2}-\\d{2}-\\d{2})\\b");
    private static final Pattern BR_DATE_REGEX = Pattern.compile("\\b(\\d{2})/(\\d{2})/(20\\d{2})\\b");
    private static final Pattern NEWS_TOPIC_REGEX = Pattern.compile("(?:sobre|acerca de)\\s+([a-z0-9\\s-]{2,32})");
    private static final Set<String> KNOWN_GLOBAL_TICKERS = Set.of(
            "NVDA", "AAPL", "MSFT", "GOOGL", "AMZN", "META", "TSLA", "KO", "VOO", "SCHD", "JNJ", "PG", "AMD", "NFLX"
    );
    private static final List<String> KNOWN_NEWS_TERMS = List.of(
            "selic", "petroleo", "dividendos", "dividendo", "fed", "copom", "ipca", "inflacao",
            "dolar", "ibovespa", "juros", "cripto", "bitcoin", "ouro", "bancos", "varejo"
    );
    private static final Pattern NTNB_REGEX = Pattern.compile("(?i)(?:ntn-?b|juro\\s*real|ipca\\+?|cair\\s*para|subir\\s*para|taxa\\s*para)[^0-9]{0,20}(\\d{1,2}(?:[.,]\\d{1,2})?)\\s*%");
    private static final Pattern NTNB_EXPLICIT = Pattern.compile("(?i)(?:ntn-?b|juro\\s*real|ipca\\+?)[^0-9]{0,20}(\\d{1,2}(?:[.,]\\d{1,2})?)\\s*%?");
    private static final Pattern APORTE_REGEX = Pattern.compile("(?i)(?:aport[a-z]*|invest[a-z]*|coloc[a-z]*|com|r\\$)\\s*(?:de\\s*)?(?:r\\$\\s*)?(\\d{1,3}(?:\\.\\d{3})+(?:,\\d{1,2})?|\\d{3,7}(?:,\\d{1,2})?)");

    private final PortfolioService portfolioService;
    private final OpportunityScannerService scannerService;
    private final AllocationTargetService allocationTargetService;
    private final NoticiasService noticiasService;
    private final ThesisConfig thesisConfig;

    private final Map<String, SessionMemory> sessions = new ConcurrentHashMap<>();

    public LocalThesisConversationEngine(
            PortfolioService portfolioService,
            OpportunityScannerService scannerService,
            AllocationTargetService allocationTargetService,
            NoticiasService noticiasService,
            ThesisConfig thesisConfig
    ) {
        this.portfolioService = portfolioService;
        this.scannerService = scannerService;
        this.allocationTargetService = allocationTargetService;
        this.noticiasService = noticiasService;
        this.thesisConfig = thesisConfig;
    }

    private enum Intent {
        NONE, OPTIONS, TICKER_ANALYSIS, COMPARE, SIMULATION, PORTFOLIO_TOPIC, NEWS
    }

    private static final class SessionMemory {
        Intent lastIntent = Intent.NONE;
        List<String> lastTickers = new ArrayList<>();
        final Set<String> shownOptionTickers = new LinkedHashSet<>();
        List<String> lastTiposAtivo = List.of("TODOS");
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
            if (isPureGreeting(qNorm) || qNorm.contains("quem e voce") || qNorm.contains("seu nome") || qNorm.contains("ze ia")) {
                return answerGreeting(sessionId, mem, rawQuestion);
            }

            // 2. Simulacao de cenario ("E se a NTN-B cair para 6,5% e eu aportar R$ 1.500?" ou aporte direto "onde investir R$ 2.000?")
            Double simNtnb = extractDouble(NTNB_EXPLICIT, rawQuestion);
            if (simNtnb == null && mem.lastIntent == Intent.SIMULATION) {
                simNtnb = extractDouble(NTNB_REGEX, rawQuestion);
            }
            Double simAporte = extractDouble(APORTE_REGEX, rawQuestion);
            boolean hasNtnbSimTrigger = simNtnb != null;
            boolean hasAporteSimTrigger = simAporte != null && (qNorm.contains("e se") || qNorm.contains("simul")
                    || qNorm.contains("cenario") || qNorm.contains("aport") || qNorm.contains("invest")
                    || qNorm.contains("aloc") || qNorm.contains("comprar") || mem.lastIntent == Intent.SIMULATION
                    || Math.abs(simAporte - thesisConfig.macro().aporteMensalPadrao()) > 1);

            if (hasNtnbSimTrigger) {
                return answerNtnbSimulation(sessionId, mem, rawQuestion, simNtnb, simAporte);
            }

            if (hasAporteSimTrigger) {
                mem.lastSimAporte = simAporte;
                return answerAporteRecommendation(sessionId, mem, qNorm, rawQuestion, BigDecimal.valueOf(simAporte), false);
            }

            // 2.5. Perguntas sobre noticias, fatos relevantes ou motivos de alta/queda
            if (isNewsQueryNormalized(qNorm)) {
                return answerNews(sessionId, mem, qNorm, rawQuestion, activeTicker);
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

    private AiChatResponse answerNews(
            String sessionId,
            SessionMemory mem,
            String qNorm,
            String rawQuestion,
            String activeTicker
    ) {
        String date = extractNewsDate(rawQuestion);
        String period = date.isBlank() ? detectNewsPeriod(qNorm) : "TODOS";
        String scope = detectNewsScope(qNorm);
        String ticker = extractNewsTicker(rawQuestion, qNorm, activeTicker, scope);
        String query = ticker.isBlank() ? extractNewsTopic(qNorm) : "";
        boolean forceRefresh = qNorm.contains("ao vivo") || qNorm.contains("rss") || qNorm.contains("atualiz");

        NoticiasResponse resp = noticiasService.buscarNoticias(
                NoticiasService.NewsFilter.of(query, ticker, scope, period, date, forceRefresh, 6)
        );
        List<String> toolsUsed = new ArrayList<>();
        toolsUsed.add("get_market_news");

        if (resp.noticias().isEmpty()) {
            String filterSummary = describeNewsFilter(ticker, query, scope, period, date);
            String emptyMsg = String.format(PT_BR,
                    "Nao encontrei noticias no filtro **%s** agora.\n\nPosso **ampliar o periodo** (ex.: ultimos 7 ou 30 dias) ou **buscar via RSS ao vivo** — basta me pedir (ex.: *\"buscar noticias ao vivo sobre %s\"*).",
                    filterSummary,
                    !ticker.isBlank() ? ticker : (!query.isBlank() ? query : "o mercado")
            );
            String ctx = ticker.isBlank() ? "NOTICIAS" : ticker;
            return finalizeReply(sessionId, mem, Intent.NEWS, emptyMsg, ctx, toolsUsed, rawQuestion);
        }

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(PT_BR, "Principais noticias encontradas (**%s**):\n\n",
                describeNewsFilter(ticker, query, scope, period, date)));
        for (NoticiaItem item : resp.noticias()) {
            sb.append(formatNewsBullet(item)).append("\n");
        }

        String thesisLink = buildNewsThesisConnection(ticker, scope, toolsUsed);
        if (!thesisLink.isBlank()) {
            sb.append("\n").append(thesisLink);
        }

        if (!ticker.isBlank()) {
            mem.lastTickers = new ArrayList<>(List.of(ticker));
        }
        String ctx = ticker.isBlank() ? "NOTICIAS" : ticker;
        return finalizeReply(sessionId, mem, Intent.NEWS, sb.toString().trim(), ctx, toolsUsed, rawQuestion);
    }

    private String buildNewsThesisConnection(String ticker, String scope, List<String> toolsUsed) {
        if (!ticker.isBlank()) {
            Optional<AssetDetailResponse> opt = portfolioService.getAssetDetail(ticker);
            if (opt.isPresent()) {
                toolsUsed.add("evaluate_b3_ticker");
                AssetDetailResponse a = opt.get();
                var ev = a.evaluation();
                return String.format(PT_BR,
                        "**Conexao com a tese (%s):** cotacao atual **R$ %.2f**, veredito **%s** (Score **%d/100**, teto **R$ %.2f**, DY **%.2f%%**). Use a noticia como contexto qualitativo sem perder a disciplina de margem de seguranca.",
                        a.ticker(), a.currentPrice().doubleValue(), ev.verdict(), ev.candivestScore(),
                        ev.applicableCeiling().doubleValue(), a.dividendYield12mPct().doubleValue());
            }
            return "";
        }
        if ("CARTEIRA".equals(scope)) {
            PortfolioSummary p = portfolioService.getConsolidatedPortfolio(null);
            if (!p.assets().isEmpty()) {
                toolsUsed.add("get_portfolio_thesis_overview");
                long buys = p.assets().stream().filter(a -> a.evaluation().verdict() == Verdict.COMPRAR).count();
                return String.format(PT_BR,
                        "**Conexao com sua carteira:** hoje voce tem **%d ativo(s) em COMPRAR** (DY medio **%.2f%%** vs NTN-B **%.2f%%**). Avalie se algum fato relevante altera fundamentos antes de aportar.",
                        buys, p.portfolioDividendYieldPct().doubleValue(), p.ntnbRealRatePct());
            }
        }
        return "";
    }

    private static String formatNewsBullet(NoticiaItem item) {
        String dateLabel = formatNewsDate(item.publicadoEm());
        String fonte = (item.fonte() == null || item.fonte().isBlank()) ? "Fonte nao informada" : item.fonte();
        return String.format(PT_BR, "• **%s** — *%s* (%s)", item.titulo(), fonte, dateLabel);
    }

    private static String formatNewsDate(String iso) {
        if (iso == null || iso.isBlank()) {
            return "data indisponivel";
        }
        try {
            return NEWS_DATE_FMT.format(Instant.parse(iso));
        } catch (DateTimeParseException e) {
            return iso;
        }
    }

    private static String describeNewsFilter(String ticker, String query, String scope, String period, String date) {
        List<String> parts = new ArrayList<>();
        if (!ticker.isBlank()) {
            parts.add("Ativo " + ticker);
        } else if (!query.isBlank()) {
            parts.add("Tema \"" + query + "\"");
        }
        if (!"TODOS".equals(scope)) {
            parts.add("Escopo " + scope);
        }
        if (!date.isBlank()) {
            parts.add("Data " + date);
        } else if (!"TODOS".equals(period)) {
            parts.add("Periodo " + period);
        }
        return parts.isEmpty() ? "Mercado geral" : String.join(" · ", parts);
    }

    private static String extractNewsDate(String rawQuestion) {
        if (rawQuestion == null) {
            return "";
        }
        Matcher iso = ISO_DATE_REGEX.matcher(rawQuestion);
        if (iso.find()) {
            return iso.group(1);
        }
        Matcher br = BR_DATE_REGEX.matcher(rawQuestion);
        if (br.find()) {
            return br.group(3) + "-" + br.group(2) + "-" + br.group(1);
        }
        return "";
    }

    private static String detectNewsPeriod(String qNorm) {
        if (qNorm.contains("hoje") || qNorm.contains("agora")) {
            return "HOJE";
        }
        if (qNorm.contains("24h") || qNorm.contains("24 horas") || qNorm.contains("ontem")) {
            return "24H";
        }
        if (qNorm.contains("7d") || qNorm.contains("7 dias") || qNorm.contains("semana")) {
            return "7D";
        }
        if (qNorm.contains("30d") || qNorm.contains("30 dias") || qNorm.contains("mes")) {
            return "30D";
        }
        return "TODOS";
    }

    private static String detectNewsScope(String qNorm) {
        if (qNorm.contains("carteira") || qNorm.contains("meus ativos")) {
            return "CARTEIRA";
        }
        if (qNorm.contains("global") || qNorm.contains("wall street") || qNorm.contains("eua")
                || qNorm.contains("exterior") || qNorm.contains("nasdaq")) {
            return "GLOBAL";
        }
        if (qNorm.contains("macro") || qNorm.contains("selic") || qNorm.contains("copom")
                || qNorm.contains("ipca") || qNorm.contains("inflacao") || qNorm.contains("fed")) {
            return "MACRO";
        }
        if (qNorm.contains("b3") || qNorm.contains("ibovespa") || qNorm.contains("bolsa brasileira")) {
            return "B3";
        }
        return "TODOS";
    }

    private static String extractNewsTicker(String rawQuestion, String qNorm, String activeTicker, String scope) {
        List<String> b3Tickers = extractTickers(rawQuestion);
        if (!b3Tickers.isEmpty()) {
            return b3Tickers.get(0);
        }
        String upper = (rawQuestion == null ? "" : rawQuestion).toUpperCase(Locale.ROOT);
        for (String token : upper.split("[^A-Z0-9]+")) {
            if (KNOWN_GLOBAL_TICKERS.contains(token)) {
                return token;
            }
        }
        boolean contextualAssetRef = activeTicker != null
                && "TODOS".equals(scope)
                && !qNorm.contains("mercado")
                && (qNorm.contains("esse ativo") || qNorm.contains("este ativo") || qNorm.contains("desse papel")
                        || qNorm.contains("por que caiu") || qNorm.contains("pq caiu")
                        || qNorm.contains("por que subiu") || qNorm.contains("pq subiu"));
        return contextualAssetRef ? activeTicker : "";
    }

    private static String extractNewsTopic(String qNorm) {
        for (String term : KNOWN_NEWS_TERMS) {
            if (qNorm.contains(term)) {
                return term;
            }
        }
        Matcher m = NEWS_TOPIC_REGEX.matcher(qNorm);
        if (m.find()) {
            String candidate = m.group(1)
                    .replaceAll("\\b(hoje|ontem|agora|mercado|carteira|semana|mes|ultimos|dias|ao vivo|rss)\\b", " ")
                    .replaceAll("\\s+", " ")
                    .trim();
            if (candidate.length() >= 3) {
                return candidate;
            }
        }
        return "";
    }

    private AiChatResponse answerGreeting(String sessionId, SessionMemory mem, String rawQuestion) {
        PortfolioSummary p = portfolioService.getConsolidatedPortfolio(null);
        if (p.assets().isEmpty()) {
            String emptyGreeting = String.format(PT_BR,
                    "Ola! Sou o **Ze IA**, seu analista quantitativo no CandInvest. Sua carteira ainda esta zerada e a NTN-B longa de referencia hoje esta em **%.2f%%**.\n\nVoce pode clicar em **Adicionar / Importar Ativos** para cadastrar seus investimentos em 1 passo ou me pedir **\"quais opcoes boas para comprar hoje?\"** para eu varrer o radar da B3 agora.",
                    p.ntnbRealRatePct());
            return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, emptyGreeting, "CARTEIRA", List.of("get_portfolio_thesis_overview"), rawQuestion);
        }
        long buyCount = p.assets().stream().filter(a -> a.evaluation().verdict() == Verdict.COMPRAR).count();
        String text = String.format(PT_BR,
                "Fala! Sou o **Ze IA** e estou olhando sua carteira e o radar da B3 aqui. Hoje voce tem **%d ativos liberados para compra** na carteira e a NTN-B longa de referencia esta em **%.2f%%**.\n\nPode perguntar do seu jeito: pedir opcoes de acoes ou FIIs (da carteira ou de fora), comparar ativos, entender por que algum papel foi bloqueado ou simular mudancas de juros e aporte.",
                buyCount, p.ntnbRealRatePct());
        return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, text, "CARTEIRA", List.of("get_portfolio_thesis_overview"), rawQuestion);
    }

    private AiChatResponse answerNtnbSimulation(
            String sessionId,
            SessionMemory mem,
            String rawQuestion,
            Double effectiveNtnb,
            Double simAporte
    ) {
        Double effectiveAporte = simAporte != null ? simAporte : mem.lastSimAporte;
        mem.lastSimAporte = effectiveAporte;

        BigDecimal aporteBd = effectiveAporte != null ? BigDecimal.valueOf(effectiveAporte) : null;
        PortfolioSummary sim = portfolioService.simulateScenario(effectiveNtnb, aporteBd, null);

        List<AssetReport> buyables = sim.assets().stream()
                .filter(a -> a.evaluation().verdict() == Verdict.COMPRAR && a.suggestedContribution().signum() > 0)
                .toList();

        String answer;
        if (buyables.isEmpty()) {
            answer = String.format(PT_BR,
                    "Com **NTN-B real em %.2f%%** e **aporte de R$ %.2f**, nenhum ativo da carteira atual atingiu selo **COMPRAR** com margem de segurança.",
                    sim.ntnbRealRatePct(), sim.plannedContribution().doubleValue());
        } else {
            String lines = buyables.stream()
                    .map(a -> String.format(PT_BR, "• **%s** — **COMPRAR** (Score %d/100 | Teto R$ %.2f) · **Aporte sugerido: R$ %.2f**",
                            a.ticker(), a.evaluation().candivestScore(),
                            a.evaluation().applicableCeiling().doubleValue(),
                            a.suggestedContribution().doubleValue()))
                    .collect(Collectors.joining("\n"));
            answer = String.format(PT_BR,
                    "Simulação com **NTN-B real em %.2f%%** e **aporte de R$ %.2f** (apenas ativos **COMPRAR**):\n\n%s",
                    sim.ntnbRealRatePct(), sim.plannedContribution().doubleValue(), lines);
        }
        return finalizeReply(sessionId, mem, Intent.SIMULATION, answer, "SIMULACAO", List.of("simulate_thesis_scenario"), rawQuestion);
    }

    private AiChatResponse answerInitialRecommendations(String sessionId, SessionMemory mem, String qNorm, String rawQuestion) {
        Double extracted = extractDouble(APORTE_REGEX, rawQuestion);
        BigDecimal valor = extracted != null ? BigDecimal.valueOf(extracted) : null;
        return answerAporteRecommendation(sessionId, mem, qNorm, rawQuestion, valor, false);
    }

    private AiChatResponse answerMoreOptions(String sessionId, SessionMemory mem, String qNorm, String rawQuestion) {
        Double extracted = extractDouble(APORTE_REGEX, rawQuestion);
        BigDecimal valor = extracted != null ? BigDecimal.valueOf(extracted) : null;
        return answerAporteRecommendation(sessionId, mem, qNorm, rawQuestion, valor, true);
    }

    private AiChatResponse answerAporteRecommendation(
            String sessionId,
            SessionMemory mem,
            String qNorm,
            String rawQuestion,
            BigDecimal valorOpt,
            boolean excludeShown
    ) {
        List<String> fallbackTipos = excludeShown ? mem.lastTiposAtivo : List.of("TODOS");
        List<String> tiposAtivo = detectTiposAtivoFilter(qNorm, fallbackTipos);
        mem.lastTiposAtivo = tiposAtivo;

        BigDecimal valor = (valorOpt != null && valorOpt.signum() > 0)
                ? valorOpt.setScale(2, RoundingMode.HALF_UP)
                : (mem.lastSimAporte != null && mem.lastSimAporte > 0
                        ? BigDecimal.valueOf(mem.lastSimAporte).setScale(2, RoundingMode.HALF_UP)
                        : BigDecimal.valueOf(thesisConfig.macro().aporteMensalPadrao()).setScale(2, RoundingMode.HALF_UP));
        mem.lastSimAporte = valor.doubleValue();

        final int defaultQtd = 5;
        List<AporteItem> buyables;

        if (!excludeShown) {
            AporteSugestaoResponse resp = scannerService.sugerirAporte(valor, tiposAtivo, defaultQtd, "SCORE", true, true);
            buyables = resp.sugestoes().stream()
                    .filter(item -> item.verdict() == Verdict.COMPRAR && item.valorSugerido().signum() > 0)
                    .toList();
        } else {
            AporteSugestaoResponse allResp = scannerService.sugerirAporte(valor, tiposAtivo, 0, "SCORE", true, true);
            List<AporteItem> allBuyables = allResp.sugestoes().stream()
                    .filter(item -> item.verdict() == Verdict.COMPRAR && item.valorSugerido().signum() > 0)
                    .toList();
            List<AporteItem> unseen = allBuyables.stream()
                    .filter(item -> !mem.shownOptionTickers.contains(item.ticker()))
                    .limit(defaultQtd)
                    .toList();
            if (unseen.isEmpty() && !allBuyables.isEmpty()) {
                String msg = String.format(PT_BR,
                        "Não há outras opções com selo **COMPRAR** no radar amplo da B3 além das já exibidas (%s). Você pode comparar essas opções, consultar um ticker específico ou ajustar a classe desejada.",
                        String.join(", ", mem.shownOptionTickers));
                return finalizeReply(sessionId, mem, Intent.OPTIONS, msg, "APORTE", List.of("sugerir_aporte"), rawQuestion);
            } else {
                buyables = redistributeAporteItems(unseen, valor);
            }
        }

        String filtroLabel = formatTiposFiltroLabel(tiposAtivo);
        if (buyables.isEmpty()) {
            String msg = String.format(PT_BR,
                    "No momento não há opções de **%s** com selo **COMPRAR** no radar amplo da B3. Tente ampliar as classes (ex.: incluir FIIs ou todos os ativos) ou consultar um ticker específico.",
                    filtroLabel);
            return finalizeReply(sessionId, mem, Intent.OPTIONS, msg, "APORTE", List.of("sugerir_aporte"), rawQuestion);
        }

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(PT_BR,
                "Opções com selo **COMPRAR** para seu aporte de **R$ %.2f** (%s):\n\n",
                valor.doubleValue(), filtroLabel));

        List<String> chosenTickers = new ArrayList<>();
        for (AporteItem item : buyables) {
            chosenTickers.add(item.ticker());
            sb.append(formatAporteItemBullet(item)).append("\n");
        }

        mem.shownOptionTickers.addAll(chosenTickers);
        mem.lastTickers = chosenTickers;
        return finalizeReply(sessionId, mem, Intent.OPTIONS, sb.toString().trim(), "APORTE", List.of("sugerir_aporte"), rawQuestion);
    }

    private List<AporteItem> redistributeAporteItems(List<AporteItem> items, BigDecimal valor) {
        if (items.isEmpty()) return List.of();
        double totalWeight = items.stream().mapToDouble(i -> Math.max(1, i.score())).sum();
        BigDecimal distributed = BigDecimal.ZERO;
        List<AporteItem> result = new ArrayList<>();
        for (int idx = 0; idx < items.size(); idx++) {
            AporteItem item = items.get(idx);
            double share = Math.max(1, item.score()) / totalWeight;
            BigDecimal amount = idx == items.size() - 1
                    ? valor.subtract(distributed).setScale(2, RoundingMode.HALF_UP)
                    : valor.multiply(BigDecimal.valueOf(share)).setScale(2, RoundingMode.HALF_UP);
            if (amount.signum() <= 0) continue;
            distributed = distributed.add(amount);
            int cotas = item.precoAtual().signum() > 0
                    ? amount.divide(item.precoAtual(), 0, RoundingMode.DOWN).intValue() : 0;
            result.add(new AporteItem(
                    item.ticker(), item.name(), item.tipoAtivo(), item.assetType(), item.sector(),
                    item.inPortfolio(), item.precoAtual(), item.verdict(), item.score(),
                    item.dyPct(), item.margemSegurancaPct(),
                    BigDecimal.valueOf(share * 100).setScale(2, RoundingMode.HALF_UP), amount, cotas,
                    item.fonteDados(), item.camposFaltantes(), item.moeda()
            ));
        }
        return result;
    }

    private String formatAporteItemBullet(AporteItem item) {
        String origem = item.inPortfolio() ? "Na carteira" : "Nova oportunidade";
        String classe = switch (item.tipoAtivo()) {
            case ACAO -> "Ação";
            case FII -> "FII";
            case ETF -> "ETF";
            case BDR -> "BDR";
            case TESOURO_SELIC -> "Tesouro Direto";
            case RENDA_FIXA -> "Renda Fixa";
            case FUNDO -> "Fundo";
            case GLOBAL -> "Global USD";
        };
        return String.format(PT_BR,
                "• **%s** (%s · %s) — **COMPRAR** | Score **%d/100** | Preço **R$ %.2f** | DY **%.2f%%** | Margem **%+.1f%%** | **Aporte: R$ %.2f** (%d cotas)",
                item.ticker(), classe, origem, item.score(),
                item.precoAtual().doubleValue(), item.dyPct().doubleValue(),
                item.margemSegurancaPct().doubleValue(),
                item.valorSugerido().doubleValue(), item.cotasSugeridas());
    }

    private static String formatTiposFiltroLabel(List<String> tiposAtivo) {
        if (tiposAtivo == null || tiposAtivo.isEmpty() || tiposAtivo.contains("TODOS")) {
            return "todas as classes · inclui novas oportunidades";
        }
        if (tiposAtivo.equals(List.of("ACAO", "ETF", "BDR"))) {
            return "Ações/ETFs/BDRs · sem FIIs";
        }
        return String.join(", ", tiposAtivo) + " · inclui novas oportunidades";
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
        if (qNorm.contains("meta") || qNorm.contains("alvo") || qNorm.contains("hibrid") || qNorm.contains("rebalance")) {
            var targets = allocationTargetService.getTargets();
            String lines = targets.metas().stream()
                    .filter(m -> m.percentualAlvo().signum() > 0 || m.percentualAtual().signum() > 0)
                    .map(m -> String.format(PT_BR, "• **%s**: alvo **%.1f%%** | atual **%.1f%%** (desvio **%+.1f p.p.**)",
                            m.classe(), m.percentualAlvo().doubleValue(), m.percentualAtual().doubleValue(), m.desvioPp().doubleValue()))
                    .collect(Collectors.joining("\n"));
            String tipoLabel = targets.personalizada() ? "personalizadas" : "padrao CandInvest";
            String text = "Suas metas de alocacao (" + tipoLabel + "):\n\n" + lines
                    + "\n\nNo modo **HIBRIDO**, o motor de aporte respeita essas metas de classe e escolhe os melhores ativos dentro de cada uma pela nota deterministica da tese Java.";
            return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, text, "METAS", List.of("get_allocation_targets"), rawQuestion);
        }

        PortfolioSummary p = portfolioService.getConsolidatedPortfolio(null);
        if (p.assets().isEmpty()) {
            String emptyMsg = String.format(PT_BR,
                    "Sua carteira ainda nao possui ativos cadastrados. Clique em **Adicionar / Importar Ativos** no topo para incluir um ticker em 1 passo ou arrastar sua planilha da B3, ou me peca **\"quais opcoes boas para comprar hoje?\"** para analisar oportunidades sob a NTN-B de **%.2f%%**.",
                    p.ntnbRealRatePct());
            return finalizeReply(sessionId, mem, Intent.PORTFOLIO_TOPIC, emptyMsg, "CARTEIRA", List.of("get_portfolio_thesis_overview"), rawQuestion);
        }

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
            Double extracted = extractDouble(APORTE_REGEX, rawQuestion);
            BigDecimal valor = extracted != null ? BigDecimal.valueOf(extracted) : p.plannedContribution();
            return answerAporteRecommendation(sessionId, mem, qNorm, rawQuestion, valor, false);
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
                || q.contains("sem fii") || q.contains("nao so fii") || q.contains("nao apenas fii")
                || q.contains("etf") || q.contains("bdr")
                || q.contains("tijolo") || q.contains("papel");
    }

    public static boolean isBroadOpportunityQuery(String rawQuestion) {
        String qNorm = normalize(rawQuestion);
        return isAskingForRecommendations(qNorm) || isAskingForOtherOptions(qNorm);
    }

    public static boolean isNewsQuery(String rawQuestion) {
        return isNewsQueryNormalized(normalize(rawQuestion));
    }

    private static boolean isNewsQueryNormalized(String q) {
        return q.contains("noticia") || q.contains("novidade") || q.contains("fato relevante")
                || q.contains("fatos relevantes") || q.contains("manchete")
                || q.contains("por que caiu") || q.contains("pq caiu")
                || q.contains("por que subiu") || q.contains("pq subiu")
                || q.contains("motivo da queda") || q.contains("motivo da alta")
                || q.contains("o que aconteceu") || q.contains("o que houve")
                || q.contains("ultimas do mercado") || q.contains("resumo do mercado")
                || q.contains("rss");
    }

    private static boolean isAskingForRecommendations(String q) {
        return q.contains("oportunidade") || q.contains("indica") || q.contains("suger") || q.contains("sugest")
                || q.contains("recomenda") || q.contains("boas para comprar") || q.contains("boa pra comprar")
                || q.contains("boa de comprar") || q.contains("bom pra comprar") || q.contains("o que comprar")
                || q.contains("quais comprar") || q.contains("quais acoes") || q.contains("quais fiis")
                || q.contains("onde investir") || q.contains("o que investir") || q.contains("onde aportar")
                || q.contains("onde alocar") || q.contains("comprar hoje") || q.contains("comprar agora")
                || q.contains("opcoes boas") || q.contains("boas opcoes") || q.contains("melhores opcoes")
                || q.contains("melhores acoes") || q.contains("melhores fiis") || q.contains("boas acoes")
                || q.contains("bons fiis") || q.contains("bons ativos") || q.contains("acoes baratas")
                || q.contains("acoes descontadas") || q.contains("pagadoras de dividendos")
                || q.contains("o que tem de bom") || q.contains("o que vale a pena")
                || q.contains("renda fixa") || q.contains("tesouro") || q.contains("cdb")
                || q.contains("lci") || q.contains("lca");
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

    private static List<String> detectTiposAtivoFilter(String q, List<String> fallback) {
        if (q.contains("tesouro") || q.contains("ntn-b") || q.contains("ipca+")) {
            return List.of("TESOURO_SELIC");
        }
        if (q.contains("renda fixa") || q.contains("cdb") || q.contains("lci") || q.contains("lca")) {
            return List.of("TESOURO_SELIC", "RENDA_FIXA", "FUNDO");
        }
        boolean excludeFii = q.contains("sem fii") || q.contains("sem fundo")
                || q.contains("nao so fii") || q.contains("nao apenas fii")
                || q.contains("tirando fii") || q.contains("exceto fii")
                || q.contains("excluir fii") || q.contains("menos fii")
                || q.contains("alem de fii") || q.contains("fora fii");
        boolean onlyStocks = q.contains("so acao") || q.contains("so acoes")
                || q.contains("apenas acao") || q.contains("apenas acoes")
                || q.contains("somente acao") || q.contains("somente acoes");
        if (excludeFii || onlyStocks) {
            return List.of("ACAO", "ETF", "BDR");
        }
        boolean onlyFii = q.contains("so fii") || q.contains("apenas fii") || q.contains("somente fii");
        if (onlyFii) {
            return List.of("FII");
        }
        if (q.contains("so etf") || q.contains("apenas etf") || q.contains("somente etf") || q.contains("etf")) {
            return List.of("ETF");
        }
        if (q.contains("so bdr") || q.contains("apenas bdr") || q.contains("somente bdr") || q.contains("bdr")) {
            return List.of("BDR");
        }
        boolean mentionsStock = q.contains("acao") || q.contains("acoes") || q.contains("empresa");
        boolean mentionsFii = q.contains("fii") || q.contains("fundo imob") || q.contains("tijolo") || q.contains("recebive");
        if (mentionsStock && !mentionsFii) {
            return List.of("ACAO");
        }
        if (mentionsFii && !mentionsStock) {
            return List.of("FII");
        }
        if (q.contains("fundo")) {
            return List.of("FUNDO", "FII");
        }
        return (fallback == null || fallback.isEmpty()) ? List.of("TODOS") : fallback;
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
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
