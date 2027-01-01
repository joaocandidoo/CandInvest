package com.candivest.application;

import com.candivest.domain.config.AiProperties;
import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AiChatRequest;
import com.candivest.domain.model.AiChatResponse;
import com.candivest.domain.model.AiExplainResponse;
import com.candivest.domain.model.AssetDetailResponse;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.NoticiaItem;
import com.candivest.domain.model.NoticiasResponse;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.domain.model.Verdict;
import com.candivest.infrastructure.ai.AiCacheRepository;
import com.candivest.infrastructure.ai.GeminiApiClient;
import com.candivest.infrastructure.ai.RuntimeAiConfigService;
import com.candivest.infrastructure.security.UserContextHolder;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

// Orquestrador do Copiloto Candivest: usa Interactions API (gemini-helium) com Function Calling nos servicos Java reais ou degrada para o motor conversacional multi-turno local.
@Service
public class AiCopilotService {

    private static final Logger log = LoggerFactory.getLogger(AiCopilotService.class);
    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final DateTimeFormatter NEWS_DATE_FMT =
            DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm").withZone(ZoneOffset.UTC);

    private final PortfolioService portfolioService;
    private final OpportunityScannerService opportunityScannerService;
    private final MarketCatalogService marketCatalogService;
    private final AllocationTargetService allocationTargetService;
    private final NoticiasService noticiasService;
    private final LocalThesisConversationEngine localConversationEngine;
    private final PrivacySanitizer privacySanitizer;
    private final GeminiApiClient geminiApiClient;
    private final RuntimeAiConfigService runtimeConfig;
    private final AiCacheRepository cacheRepository;
    private final ThesisConfig thesisConfig;
    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    public AiCopilotService(
            PortfolioService portfolioService,
            OpportunityScannerService opportunityScannerService,
            MarketCatalogService marketCatalogService,
            AllocationTargetService allocationTargetService,
            NoticiasService noticiasService,
            LocalThesisConversationEngine localConversationEngine,
            PrivacySanitizer privacySanitizer,
            GeminiApiClient geminiApiClient,
            RuntimeAiConfigService runtimeConfig,
            AiCacheRepository cacheRepository,
            ThesisConfig thesisConfig,
            AiProperties aiProperties,
            ObjectMapper objectMapper
    ) {
        this.portfolioService = portfolioService;
        this.opportunityScannerService = opportunityScannerService;
        this.marketCatalogService = marketCatalogService;
        this.allocationTargetService = allocationTargetService;
        this.noticiasService = noticiasService;
        this.localConversationEngine = localConversationEngine;
        this.privacySanitizer = privacySanitizer;
        this.geminiApiClient = geminiApiClient;
        this.runtimeConfig = runtimeConfig;
        this.cacheRepository = cacheRepository;
        this.thesisConfig = thesisConfig;
        this.aiProperties = aiProperties;
        this.objectMapper = objectMapper;
    }

    public Map<String, Object> getAiStatus() {
        return runtimeConfig.getPublicStatus();
    }

    public Map<String, Object> updateAiConfig(String apiKey, String model, boolean clearKey) {
        return runtimeConfig.updateRuntimeConfig(apiKey, model, clearKey);
    }

    public AiExplainResponse explainPortfolio() {
        PortfolioSummary summary = portfolioService.getConsolidatedPortfolio(null);
        var targets = allocationTargetService.getTargets();
        Map<String, Object> publicPayload = privacySanitizer.toPublicPortfolioContext(summary, thesisConfig, targets);
        String activeModel = runtimeConfig.activeModel();

        try {
            String contextJson = objectMapper.writeValueAsString(publicPayload);
            String cacheKey = AiCacheRepository.sha256Key("PORTFOLIO_EXPLAIN", activeModel, contextJson);

            Optional<String> cached = cacheRepository.findValid(cacheKey, Instant.now());
            if (cached.isPresent() && runtimeConfig.hasApiKey()) {
                return new AiExplainResponse(cached.get(), activeModel + " (cache SQLite)", true, Instant.now().toString());
            }

            if (runtimeConfig.hasApiKey()) {
                Map<String, Object> req = new LinkedHashMap<>();
                req.put("model", activeModel);
                req.put("system_instruction", aiProperties.prompts().explainSystem());
                req.put("input", "Gere o parecer executivo para este snapshot publico da carteira:\n" + contextJson);

                Optional<GeminiApiClient.InteractionResult> res = geminiApiClient.createInteraction(req);
                if (res.isPresent() && !res.get().outputText().isBlank()) {
                    String text = res.get().outputText();
                    cacheRepository.save(cacheKey, "PORTFOLIO_EXPLAIN", activeModel, text,
                            Instant.now(), Duration.ofHours(Math.max(1, aiProperties.cacheTtlHours())));
                    return new AiExplainResponse(text, activeModel, false, Instant.now().toString());
                }
            }
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("Falha ao gerar parecer executivo via Gemini; usando fallback deterministico: {}", e.getMessage());
        }

        return new AiExplainResponse(
                buildDeterministicExecutiveExplain(summary),
                "Fallback Deterministico (ThesisEngine)",
                false,
                Instant.now().toString()
        );
    }

    public AiChatResponse chat(AiChatRequest request) {
        String sanitizedQuestion = privacySanitizer.sanitizeText(request.question());
        if (sanitizedQuestion.isBlank()) {
            sanitizedQuestion = "Como esta minha carteira hoje?";
        }

        String activeTicker = request.ticker() == null || request.ticker().isBlank()
                ? null
                : request.ticker().trim().toUpperCase(Locale.ROOT);
        long userId = UserContextHolder.getUserIdOrDefault(1L);
        String rawSession = request.sessionId() == null || request.sessionId().isBlank()
                ? "default"
                : request.sessionId().trim();
        String sessionId = "u" + userId + ":" + rawSession;

        if (runtimeConfig.hasApiKey()) {
            String recentContext = localConversationEngine.getRecentHistoryContext(sessionId);
            boolean isFirstTurn = (request.previousInteractionId() == null || request.previousInteractionId().isBlank())
                    && recentContext.isBlank();

            String fullPrompt = buildGeminiPrompt(sanitizedQuestion, activeTicker, request.previousInteractionId(), recentContext);
            String activeModel = runtimeConfig.activeModel();
            String cacheKey = AiCacheRepository.sha256Key("AI_CHAT_FIRST_U" + userId, activeModel, fullPrompt);

            if (isFirstTurn) {
                Optional<String> cached = cacheRepository.findValid(cacheKey, Instant.now());
                if (cached.isPresent()) {
                    localConversationEngine.recordTurn(sessionId, sanitizedQuestion, cached.get());
                    return new AiChatResponse(
                            cached.get(),
                            activeModel + " (cache SQLite)",
                            activeTicker == null ? "CARTEIRA" : activeTicker,
                            "",
                            true,
                            List.of()
                    );
                }
            }

            Optional<AiChatResponse> liveReply = runGeminiWithToolCalling(
                    fullPrompt, activeTicker, request.previousInteractionId(), cacheKey, isFirstTurn, activeModel
            );
            if (liveReply.isPresent()) {
                localConversationEngine.recordTurn(sessionId, sanitizedQuestion, liveReply.get().answer());
                return liveReply.get();
            }
        }

        return localConversationEngine.reply(sanitizedQuestion, activeTicker, sessionId);
    }

    private String buildGeminiPrompt(String question, String activeTicker, String previousInteractionId, String recentContext) {
        StringBuilder sb = new StringBuilder();
        if ((previousInteractionId == null || previousInteractionId.isBlank()) && !recentContext.isBlank()) {
            sb.append("[Contexto recente desta conversa:\n").append(recentContext).append("\n]\n");
        }
        boolean isNewsRequest = LocalThesisConversationEngine.isNewsQuery(question);
        boolean isBroadSearch = LocalThesisConversationEngine.isBroadOpportunityQuery(question)
                && (activeTicker == null || !question.toUpperCase(Locale.ROOT).contains(activeTicker));
        if (isNewsRequest) {
            sb.append("[Intencao: consulta de noticias reais; chame obrigatoriamente get_market_news e cite titulo, fonte e data] ");
        }
        if (activeTicker != null && !isBroadSearch) {
            sb.append("[Ativo aberto na tela: ").append(activeTicker).append("] ");
        } else if (isBroadSearch) {
            sb.append("[Intencao: busca ampla de oportunidades no catalogo completo de mercado; priorize search_market_catalog ou sugerir_aporte em vez de evaluate_b3_ticker] ");
        }
        sb.append(question);
        return sb.toString();
    }

    private Optional<AiChatResponse> runGeminiWithToolCalling(
            String prompt,
            String activeTicker,
            String previousInteractionId,
            String cacheKey,
            boolean canUseCache,
            String activeModel
    ) {
        List<Map<String, Object>> tools = buildToolDeclarations();
        List<String> toolsUsed = new ArrayList<>();

        Map<String, Object> req = new LinkedHashMap<>();
        req.put("model", activeModel);
        req.put("system_instruction", aiProperties.prompts().copilotSystem());
        req.put("input", prompt);
        req.put("tools", tools);
        if (previousInteractionId != null && !previousInteractionId.isBlank()) {
            req.put("previous_interaction_id", previousInteractionId);
        }

        Optional<GeminiApiClient.InteractionResult> currentOpt = geminiApiClient.createInteraction(req);
        if (currentOpt.isEmpty() && previousInteractionId != null && !previousInteractionId.isBlank()) {
            // Se o interactionId anterior expirou, tenta novamente sem previous_interaction_id mantendo a conversa fluida.
            req.remove("previous_interaction_id");
            currentOpt = geminiApiClient.createInteraction(req);
        }
        if (currentOpt.isEmpty()) {
            return Optional.empty();
        }

        GeminiApiClient.InteractionResult current = currentOpt.get();
        int rounds = 0;

        while (!current.functionCalls().isEmpty() && rounds < 3) {
            rounds++;
            List<Map<String, Object>> toolOutputs = new ArrayList<>();
            for (GeminiApiClient.FunctionCall fc : current.functionCalls()) {
                toolsUsed.add(fc.name());
                String resultJson = executeJavaTool(fc.name(), fc.arguments());
                toolOutputs.add(Map.of(
                        "type", "function_result",
                        "name", fc.name(),
                        "call_id", fc.id(),
                        "result", List.of(Map.of("type", "text", "text", resultJson))
                ));
            }

            Map<String, Object> followUp = new LinkedHashMap<>();
            followUp.put("model", activeModel);
            followUp.put("system_instruction", aiProperties.prompts().copilotSystem());
            followUp.put("tools", tools);
            followUp.put("previous_interaction_id", current.id());
            followUp.put("input", toolOutputs);

            Optional<GeminiApiClient.InteractionResult> nextOpt = geminiApiClient.createInteraction(followUp);
            if (nextOpt.isEmpty()) {
                return Optional.empty();
            }
            current = nextOpt.get();
        }

        if (current.outputText().isBlank()) {
            return Optional.empty();
        }

        if (canUseCache) {
            cacheRepository.save(cacheKey, "AI_CHAT_FIRST", activeModel, current.outputText(),
                    Instant.now(), Duration.ofHours(Math.max(1, aiProperties.cacheTtlHours())));
        }

        return Optional.of(new AiChatResponse(
                current.outputText(),
                activeModel,
                activeTicker == null ? "CARTEIRA" : activeTicker,
                current.id(),
                false,
                toolsUsed
        ));
    }

    String executeJavaTool(String toolName, JsonNode args) {
        try {
            return switch (toolName) {
                case "get_portfolio_thesis_overview" -> {
                    PortfolioSummary s = portfolioService.getConsolidatedPortfolio(null);
                    var targets = allocationTargetService.getTargets();
                    yield objectMapper.writeValueAsString(privacySanitizer.toPublicPortfolioContext(s, thesisConfig, targets));
                }
                case "get_allocation_targets" -> objectMapper.writeValueAsString(allocationTargetService.getTargets());
                case "evaluate_b3_ticker" -> {
                    String ticker = args.path("ticker").asText("");
                    Optional<AssetDetailResponse> detail = portfolioService.getAssetDetail(ticker);
                    if (detail.isEmpty()) {
                        yield "{\"error\":\"Ticker nao encontrado na B3\"}";
                    }
                    AssetDetailResponse a = detail.get();
                    yield objectMapper.writeValueAsString(Map.of(
                            "ticker", a.ticker(),
                            "name", a.name(),
                            "sector", a.sector(),
                            "currentPrice", a.currentPrice(),
                            "dividendYield12mPct", a.dividendYield12mPct(),
                            "roePct", a.roePct(),
                            "netDebtToEbitda", a.netDebtToEbitda(),
                            "evaluation", a.evaluation(),
                            "risks", a.risks(),
                            "catalysts", a.catalysts()
                    ));
                }
                case "simulate_thesis_scenario" -> {
                    Double ntnbPct = args.hasNonNull("ntnb_real_pct") ? args.get("ntnb_real_pct").asDouble() : null;
                    Double bazinPct = args.hasNonNull("bazin_floor_pct") ? args.get("bazin_floor_pct").asDouble() : null;
                    BigDecimal aporte = args.hasNonNull("monthly_contribution")
                            ? BigDecimal.valueOf(args.get("monthly_contribution").asDouble())
                            : null;
                    PortfolioSummary sim = portfolioService.simulateScenario(ntnbPct, aporte, bazinPct);
                    yield objectMapper.writeValueAsString(buildSimulationMap(sim));
                }
                case "sugerir_aporte" -> handleSugerirAporteTool(args);
                case "get_opportunities_now" -> objectMapper.writeValueAsString(opportunityScannerService.scanNow());
                case "search_market_catalog" -> handleSearchCatalogTool(args);
                case "explore_b3_alternatives" -> handleExploreAlternativesTool(args);
                case "get_market_news" -> handleGetMarketNewsTool(args);
                default -> "{\"error\":\"Ferramenta desconhecida\"}";
            };
        } catch (JsonProcessingException | RuntimeException e) {
            log.warn("Falha ao executar ferramenta Java '{}': {}", toolName, e.getMessage());
            return "{\"error\":\"Falha ao executar calculo Java: " + e.getMessage() + "\"}";
        }
    }

    private String handleSugerirAporteTool(JsonNode args) throws JsonProcessingException {
        BigDecimal valor = args.hasNonNull("valor")
                ? BigDecimal.valueOf(args.get("valor").asDouble())
                : BigDecimal.valueOf(thesisConfig.macro().aporteMensalPadrao());
        List<String> tipos = new ArrayList<>();
        JsonNode tiposNode = args.path("tipos_ativo");
        if (tiposNode.isArray()) {
            tiposNode.forEach(n -> tipos.add(n.asText("").trim().toUpperCase(Locale.ROOT)));
        }
        int qtd = args.hasNonNull("qtd_opcoes") ? args.get("qtd_opcoes").asInt(5) : 5;
        String ordenarPor = args.path("ordenar_por").asText("SCORE");
        String modoAlocacao = args.path("modo_alocacao").asText("TESE_AUTO");
        boolean incluirFora = !args.has("incluir_fora_da_carteira") || args.path("incluir_fora_da_carteira").asBoolean(true);
        return objectMapper.writeValueAsString(opportunityScannerService.sugerirAporte(
                valor, tipos.isEmpty() ? List.of("TODOS") : tipos, qtd, ordenarPor, true, incluirFora, modoAlocacao, "BRL"));
    }

    private String handleSearchCatalogTool(JsonNode args) throws JsonProcessingException {
        List<String> tipos = new ArrayList<>();
        JsonNode tn = args.path("tipos_ativo");
        if (tn.isArray()) {
            tn.forEach(n -> tipos.add(n.asText("")));
        }
        List<String> vereditos = new ArrayList<>();
        JsonNode vn = args.path("vereditos");
        if (vn.isArray()) {
            vn.forEach(n -> vereditos.add(n.asText("")));
        }
        String setor = args.path("setor").asText("");
        String busca = args.path("busca").asText("");
        String ordenarPor = args.path("ordenar_por").asText("SCORE");
        int limite = args.hasNonNull("limite") ? args.get("limite").asInt(10) : 10;
        return objectMapper.writeValueAsString(marketCatalogService.searchOpportunities(
                tipos.isEmpty() ? List.of("TODOS") : tipos,
                vereditos.isEmpty() ? List.of("COMPRAR") : vereditos,
                setor, busca, ordenarPor, limite, 1
        ));
    }

    private String handleExploreAlternativesTool(JsonNode args) throws JsonProcessingException {
        Set<String> excluded = new HashSet<>();
        JsonNode exNode = args.path("exclude_tickers");
        if (exNode.isArray()) {
            exNode.forEach(n -> excluded.add(n.asText("").trim().toUpperCase(Locale.ROOT)));
        }
        String cls = args.path("asset_class").asText("ALL").toUpperCase(Locale.ROOT);
        boolean outsideOnly = args.path("outside_portfolio_only").asBoolean(false);
        List<String> tipos = switch (cls) {
            case "ACAO" -> List.of("ACAO");
            case "FII" -> List.of("FII");
            default -> List.of("TODOS");
        };
        var resp = marketCatalogService.searchOpportunities(
                tipos, List.of("COMPRAR"), null, null, "SCORE", 50, 1
        );
        var filtered = resp.items().stream()
                .filter(c -> !excluded.contains(c.ticker()))
                .filter(c -> !outsideOnly || !c.inPortfolio())
                .limit(8)
                .toList();
        return objectMapper.writeValueAsString(filtered);
    }

    private String handleGetMarketNewsTool(JsonNode args) throws JsonProcessingException {
        String ticker = args.path("ticker").asText("");
        String query = args.path("query").asText("");
        String scope = args.path("scope").asText("TODOS");
        String period = args.path("period").asText("TODOS");
        String date = args.path("date").asText("");
        boolean forceRefresh = args.path("force_refresh").asBoolean(false);
        int limit = args.hasNonNull("limit") ? args.get("limit").asInt(8) : 8;

        NoticiasResponse resp = noticiasService.buscarNoticias(
                NoticiasService.NewsFilter.of(query, ticker, scope, period, date, forceRefresh, limit)
        );
        List<Map<String, String>> items = resp.noticias().stream()
                .map(AiCopilotService::toNewsToolItem)
                .toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chave", resp.chave());
        payload.put("doCache", resp.doCache());
        payload.put("atualizadaEm", resp.atualizadaEm());
        payload.put("total", items.size());
        payload.put("noticias", items);
        if (items.isEmpty()) {
            payload.put("orientacao", "Nenhuma noticia encontrada para este filtro; avise com transparencia e ofereca ampliar o periodo ou buscar via RSS ao vivo (force_refresh=true).");
        }
        return objectMapper.writeValueAsString(payload);
    }

    private static Map<String, String> toNewsToolItem(NoticiaItem item) {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("titulo", item.titulo());
        map.put("fonte", item.fonte());
        map.put("data", formatNewsDate(item.publicadoEm()));
        map.put("publicadoEm", item.publicadoEm());
        map.put("resumo", item.resumo());
        map.put("url", item.url());
        map.put("chave", item.chave());
        return map;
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

    private Map<String, Object> buildSimulationMap(PortfolioSummary sim) {
        List<Map<String, Object>> items = sim.assets().stream()
                .filter(a -> a.evaluation().verdict() == Verdict.COMPRAR && a.suggestedContribution().signum() > 0)
                .map(a -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ticker", a.ticker());
                    m.put("verdict", a.evaluation().verdict().name());
                    m.put("score", a.evaluation().candivestScore());
                    m.put("newCeiling", a.evaluation().applicableCeiling());
                    m.put("safetyMarginPct", a.evaluation().safetyMarginPct());
                    m.put("spreadOverNtnbPp", a.evaluation().spreadOverNtnbPp());
                    m.put("suggestedContribution", a.suggestedContribution());
                    return m;
                }).toList();

        return Map.of(
                "simulatedNtnbRealPct", sim.ntnbRealRatePct(),
                "plannedContribution", sim.plannedContribution(),
                "hhi", sim.hhiConcentration(),
                "assets", items
        );
    }

    private String buildDeterministicExecutiveExplain(PortfolioSummary p) {
        String byVerdict = p.assets().stream()
                .collect(Collectors.groupingBy(a -> a.evaluation().verdict(), Collectors.mapping(AssetReport::ticker, Collectors.joining(", "))))
                .entrySet().stream()
                .map(e -> "• **" + e.getKey() + "**: " + e.getValue())
                .collect(Collectors.joining("\n"));

        String alerts = p.concentrationAlerts().isEmpty()
                ? "Concentracao dentro dos limites da tese."
                : "Atencao de concentracao: " + String.join(" ", p.concentrationAlerts());

        return String.format(PT_BR,
                "**Parecer Executivo da Carteira (Tese Candivest)**\n\n"
                        + "1. **Diversificacao & Renda:** HHI em **%s** (**%s ativos efetivos**), DY medio da carteira em **%.2f%%** frente a NTN-B real de **%.2f%%**. %s\n"
                        + "2. **Classificacao Atual pela Tese:**\n%s\n"
                        + "3. **Disciplina de Aporte:** Direcionar novos aportes exclusivamente aos ativos em **COMPRAR** para elevar a renda passiva sem girar patrimonio.\n\n"
                        + "*(Parecer gerado pelo motor deterministico da tese Candivest; estudo tecnico, nao recomendacao de investimento.)*",
                p.hhiConcentration(), p.effectiveAssetCount(), p.portfolioDividendYieldPct().doubleValue(),
                p.ntnbRealRatePct(), alerts, byVerdict
        );
    }

    private List<Map<String, Object>> buildToolDeclarations() {
        return List.of(
                Map.of(
                        "type", "function",
                        "name", "get_portfolio_thesis_overview",
                        "description", "Retorna os pesos percentuais, HHI, N efetivo, DY, metas de alocacao e vereditos da carteira atual calculados pelo motor Java.",
                        "parameters", Map.of("type", "object", "properties", Map.of())
                ),
                Map.of(
                        "type", "function",
                        "name", "get_allocation_targets",
                        "description", "Retorna as metas percentuais de alocacao por classe definidas pelo usuario (ACAO, FII, ETF, BDR, RENDA_FIXA, TESOURO_SELIC, FUNDO, GLOBAL) comparadas com o peso atual e o desvio em p.p.",
                        "parameters", Map.of("type", "object", "properties", Map.of())
                ),
                Map.of(
                        "type", "function",
                        "name", "evaluate_b3_ticker",
                        "description", "Avalia qualquer acao ou FII da B3 no ThesisEngine Java devolvendo cotacao, tetos (Bazin 6%, NTN-B, Graham, P/VP), nota e regras.",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of("ticker", Map.of("type", "string", "description", "Codigo B3, ex: BBAS3, ITUB4, MXRF11")),
                                "required", List.of("ticker")
                        )
                ),
                Map.of(
                        "type", "function",
                        "name", "simulate_thesis_scenario",
                        "description", "Simula no motor Java uma mudanca na taxa real da NTN-B, no piso do Bazin e/ou no valor do aporte mensal.",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "ntnb_real_pct", Map.of("type", "number", "description", "Nova taxa real da NTN-B em percentual, ex: 6.5 para 6,5%"),
                                        "monthly_contribution", Map.of("type", "number", "description", "Valor do aporte mensal em R$, ex: 1500"),
                                        "bazin_floor_pct", Map.of("type", "number", "description", "Opcional: piso de DY do Bazin em percentual, ex: 6.0")
                                )
                        )
                ),
                Map.of(
                        "type", "function",
                        "name", "sugerir_aporte",
                        "description", "Calcula sugestoes de aporte no universo amplo da B3 retornando apenas ativos COMPRAR com valorSugerido > 0. Use para qualquer pergunta de aporte ou indicacao de compra.",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "valor", Map.of("type", "number", "description", "Valor do aporte em R$, ex: 1000"),
                                        "tipos_ativo", Map.of("type", "array", "items", Map.of("type", "string"), "description", "Classes desejadas: TODOS, ACAO, FII, ETF, BDR, RENDA_FIXA"),
                                        "qtd_opcoes", Map.of("type", "integer", "description", "Quantidade de opcoes (padrao 5)"),
                                        "ordenar_por", Map.of("type", "string", "enum", List.of("SCORE", "MARGEM_SEGURANCA", "DY")),
                                        "incluir_fora_da_carteira", Map.of("type", "boolean", "description", "Padrao true para incluir oportunidades fora da carteira")
                                )
                        )
                ),
                Map.of(
                        "type", "function",
                        "name", "search_market_catalog",
                        "description", "Busca oportunidades no catalogo completo de mercado (Acoes, FIIs, ETFs, BDRs, Tesouro Direto, Renda Fixa e Fundos) no SQLite com filtros de classe, veredito, setor e ordenacao.",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "tipos_ativo", Map.of("type", "array", "items", Map.of("type", "string"), "description", "TODOS, ACAO, FII, ETF, BDR, TESOURO_SELIC, RENDA_FIXA, FUNDO"),
                                        "vereditos", Map.of("type", "array", "items", Map.of("type", "string"), "description", "TODOS, COMPRAR, AGUARDAR, CARO, EVITAR, INCONCLUSIVO"),
                                        "setor", Map.of("type", "string", "description", "Filtro opcional por setor"),
                                        "busca", Map.of("type", "string", "description", "Filtro opcional por ticker ou nome"),
                                        "ordenar_por", Map.of("type", "string", "enum", List.of("SCORE", "DY", "MARGEM_SEGURANCA", "PVP", "PL", "LIQUIDEZ", "RENTABILIDADE")),
                                        "limite", Map.of("type", "integer", "description", "Maximo de itens (padrao 10)")
                                )
                        )
                ),
                Map.of(
                        "type", "function",
                        "name", "get_opportunities_now",
                        "description", "Lista apenas os ativos da B3 que estao com veredito COMPRAR na cotacao em tempo real deste exato instante.",
                        "parameters", Map.of("type", "object", "properties", Map.of())
                ),
                Map.of(
                        "type", "function",
                        "name", "explore_b3_alternatives",
                        "description", "Busca novas opcoes de acoes e FIIs no radar da B3 avaliadas pelo ThesisEngine Java, permitindo excluir ativos ja sugeridos antes.",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "exclude_tickers", Map.of("type", "array", "items", Map.of("type", "string"), "description", "Tickers ja mostrados na conversa para nao repetir"),
                                        "asset_class", Map.of("type", "string", "enum", List.of("ALL", "ACAO", "FII"), "description", "Filtro por classe de ativo"),
                                        "outside_portfolio_only", Map.of("type", "boolean", "description", "Se verdadeiro, traz apenas ativos fora da carteira atual")
                                )
                        )
                ),
                Map.of(
                        "type", "function",
                        "name", "get_market_news",
                        "description", "Busca noticias reais de mercado financeiro, fatos relevantes, novidades da carteira ou de ativos especificos no cache SQLite e via RSS sob demanda.",
                        "parameters", Map.of(
                                "type", "object",
                                "properties", Map.of(
                                        "ticker", Map.of("type", "string", "description", "Codigo do ativo, ex: PETR4, MXRF11, NVDA"),
                                        "query", Map.of("type", "string", "description", "Termo livre de busca, ex: Selic, petroleo, dividendos, Fed"),
                                        "scope", Map.of("type", "string", "enum", List.of("TODOS", "CARTEIRA", "B3", "GLOBAL", "MACRO"), "description", "Escopo das noticias"),
                                        "period", Map.of("type", "string", "enum", List.of("HOJE", "24H", "7D", "30D", "TODOS"), "description", "Janela temporal das noticias"),
                                        "date", Map.of("type", "string", "description", "Data exata no formato YYYY-MM-DD"),
                                        "force_refresh", Map.of("type", "boolean", "description", "Se verdadeiro, consulta o feed RSS ao vivo ignorando TTL de cache"),
                                        "limit", Map.of("type", "integer", "description", "Quantidade maxima de noticias (padrao 8)")
                                )
                        )
                )
        );
    }
}
