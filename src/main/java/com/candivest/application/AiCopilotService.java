package com.candivest.application;

import com.candivest.application.OpportunityScannerService.RadarCandidate;
import com.candivest.domain.config.AiProperties;
import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AiChatRequest;
import com.candivest.domain.model.AiChatResponse;
import com.candivest.domain.model.AiExplainResponse;
import com.candivest.domain.model.AssetDetailResponse;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.infrastructure.ai.AiCacheRepository;
import com.candivest.infrastructure.ai.GeminiApiClient;
import com.candivest.infrastructure.ai.RuntimeAiConfigService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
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

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    private final PortfolioService portfolioService;
    private final OpportunityScannerService opportunityScannerService;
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
        Map<String, Object> publicPayload = privacySanitizer.toPublicPortfolioContext(summary, thesisConfig);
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
        } catch (Exception ignored) {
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
        String sessionId = request.sessionId() == null || request.sessionId().isBlank()
                ? "default"
                : request.sessionId().trim();

        if (runtimeConfig.hasApiKey()) {
            String recentContext = localConversationEngine.getRecentHistoryContext(sessionId);
            boolean isFirstTurn = (request.previousInteractionId() == null || request.previousInteractionId().isBlank())
                    && recentContext.isBlank();

            String fullPrompt = buildGeminiPrompt(sanitizedQuestion, activeTicker, request.previousInteractionId(), recentContext);
            String activeModel = runtimeConfig.activeModel();
            String cacheKey = AiCacheRepository.sha256Key("AI_CHAT_FIRST", activeModel, fullPrompt);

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
        if (activeTicker != null) {
            sb.append("[Ativo aberto na tela: ").append(activeTicker).append("] ");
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

    private String executeJavaTool(String toolName, JsonNode args) {
        try {
            return switch (toolName) {
                case "get_portfolio_thesis_overview" -> {
                    PortfolioSummary s = portfolioService.getConsolidatedPortfolio(null);
                    yield objectMapper.writeValueAsString(privacySanitizer.toPublicPortfolioContext(s, thesisConfig));
                }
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
                case "get_opportunities_now" -> objectMapper.writeValueAsString(opportunityScannerService.scanNow());
                case "explore_b3_alternatives" -> {
                    Set<String> excluded = new HashSet<>();
                    JsonNode exNode = args.path("exclude_tickers");
                    if (exNode.isArray()) {
                        exNode.forEach(n -> excluded.add(n.asText("").trim().toUpperCase(Locale.ROOT)));
                    }
                    String cls = args.path("asset_class").asText("ALL").toUpperCase(Locale.ROOT);
                    boolean outsideOnly = args.path("outside_portfolio_only").asBoolean(false);

                    List<RadarCandidate> filtered = opportunityScannerService.scanFullRadar().stream()
                            .filter(c -> !excluded.contains(c.ticker()))
                            .filter(c -> !outsideOnly || !c.inPortfolio())
                            .filter(c -> switch (cls) {
                                case "ACAO" -> !c.assetType().isFii();
                                case "FII" -> c.assetType().isFii();
                                default -> true;
                            })
                            .limit(8)
                            .toList();
                    yield objectMapper.writeValueAsString(filtered);
                }
                default -> "{\"error\":\"Ferramenta desconhecida\"}";
            };
        } catch (Exception e) {
            return "{\"error\":\"Falha ao executar calculo Java: " + e.getMessage() + "\"}";
        }
    }

    private Map<String, Object> buildSimulationMap(PortfolioSummary sim) {
        List<Map<String, Object>> items = sim.assets().stream().map(a -> {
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
                        "description", "Retorna os pesos percentuais, HHI, N efetivo, DY e vereditos da carteira atual calculados pelo motor Java.",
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
                )
        );
    }
}
