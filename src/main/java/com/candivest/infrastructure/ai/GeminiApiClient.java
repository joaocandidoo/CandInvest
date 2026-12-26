package com.candivest.infrastructure.ai;

import com.candivest.domain.config.AiProperties;
import com.candivest.domain.model.ExtractedFundamentals;
import com.candivest.domain.model.QualitativeRedFlags;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// Cliente HTTP nativo para Google Gemini Interactions API (POST /v1/interactions) e Decisions API (POST /v1beta/decisions).
@Component
public class GeminiApiClient {

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final AiProperties properties;
    private final RuntimeAiConfigService runtimeConfig;

    public GeminiApiClient(ObjectMapper objectMapper, AiProperties properties, RuntimeAiConfigService runtimeConfig) {
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.runtimeConfig = runtimeConfig;
    }

    public record FunctionCall(String id, String name, JsonNode arguments) {}

    public record InteractionResult(
            String id,
            String status,
            String outputText,
            List<FunctionCall> functionCalls
    ) {}

    public Optional<InteractionResult> createInteraction(Map<String, Object> body) {
        if (!runtimeConfig.hasApiKey()) {
            return Optional.empty();
        }
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(properties.interactionsUrl()))
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", runtimeConfig.apiKey())
                    .header("Api-Revision", properties.apiRevision())
                    .timeout(Duration.ofSeconds(30))
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            return Optional.of(parseInteractionResponse(objectMapper, response.body()));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    public Optional<ExtractedFundamentals> extractPdfFundamentals(byte[] pdfBytes) {
        if (!runtimeConfig.hasApiKey() || pdfBytes == null || pdfBytes.length == 0) {
            return Optional.empty();
        }
        String base64Pdf = Base64.getEncoder().encodeToString(pdfBytes);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", runtimeConfig.activeModel());
        body.put("input", List.of(
                Map.of("type", "document", "data", base64Pdf, "mime_type", "application/pdf"),
                Map.of("type", "text", "text", properties.prompts().pdfExtractPrompt())
        ));
        body.put("response_format", Map.of(
                "type", "text",
                "mime_type", "application/json",
                "schema", buildExtractedFundamentalsSchema()
        ));

        return createInteraction(body)
                .map(InteractionResult::outputText)
                .filter(txt -> txt != null && !txt.isBlank())
                .flatMap(txt -> parseExtractedFundamentals(objectMapper, txt));
    }

    public Optional<QualitativeRedFlags> evaluatePdfRedFlags(byte[] pdfBytes, String ticker, String docName) {
        if (!runtimeConfig.hasApiKey() || pdfBytes == null || pdfBytes.length == 0) {
            return Optional.empty();
        }
        try {
            String base64Pdf = Base64.getEncoder().encodeToString(pdfBytes);

            Map<String, Object> questions = new LinkedHashMap<>();
            questions.put("credit_or_tenant_risk", Map.of(
                    "type", "noul",
                    "instructions", properties.prompts().redFlagCredit()
            ));
            questions.put("regulatory_or_provision_risk", Map.of(
                    "type", "noul",
                    "instructions", properties.prompts().redFlagRegulatory()
            ));
            questions.put("dilution_or_nonrecurring_dy", Map.of(
                    "type", "noul",
                    "instructions", properties.prompts().redFlagDilution()
            ));

            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", properties.decisionModel());
            payload.put("input", List.of(
                    Map.of("type", "document", "data", base64Pdf, "mime_type", "application/pdf")
            ));
            payload.put("questions", questions);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(properties.decisionsUrl()))
                    .header("Content-Type", "application/json")
                    .header("x-goog-api-key", runtimeConfig.apiKey())
                    .timeout(Duration.ofSeconds(25))
                    .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(payload)))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return Optional.empty();
            }
            return Optional.of(parseDecisionsRedFlags(
                    objectMapper,
                    response.body(),
                    ticker,
                    docName,
                    properties.decisionModel(),
                    properties.redFlagThreshold()
            ));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    public static InteractionResult parseInteractionResponse(ObjectMapper mapper, String rawJson) throws Exception {
        JsonNode root = mapper.readTree(rawJson);
        String id = root.path("id").asText("");
        String status = root.path("status").asText("completed");

        List<FunctionCall> functionCalls = new ArrayList<>();
        StringBuilder trailingText = new StringBuilder();

        JsonNode steps = root.path("steps");
        if (steps.isArray()) {
            for (JsonNode step : steps) {
                String type = step.path("type").asText("");
                if ("function_call".equals(type)) {
                    trailingText.setLength(0);
                    functionCalls.add(new FunctionCall(
                            step.path("id").asText(""),
                            step.path("name").asText(""),
                            step.path("arguments")
                    ));
                } else if ("model_output".equals(type)) {
                    JsonNode content = step.path("content");
                    if (content.isArray()) {
                        for (JsonNode part : content) {
                            if ("text".equals(part.path("type").asText(""))) {
                                trailingText.append(part.path("text").asText(""));
                            }
                        }
                    }
                }
            }
        }

        if (trailingText.isEmpty() && root.hasNonNull("output_text")) {
            trailingText.append(root.path("output_text").asText(""));
        }

        return new InteractionResult(id, status, trailingText.toString().trim(), functionCalls);
    }

    public static Optional<ExtractedFundamentals> parseExtractedFundamentals(ObjectMapper mapper, String jsonText) {
        try {
            return Optional.of(mapper.readValue(jsonText, ExtractedFundamentals.class));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    // gemini-decision-2 retorna noul no intervalo completo [0, 1] com 0 tokens de saida.
    public static QualitativeRedFlags parseDecisionsRedFlags(
            ObjectMapper mapper,
            String rawJson,
            String ticker,
            String docName,
            String model,
            double threshold
    ) throws Exception {
        JsonNode answers = mapper.readTree(rawJson).path("answers");
        return new QualitativeRedFlags(
                ticker == null ? "N/D" : ticker.toUpperCase(),
                readNoulItem(answers.path("credit_or_tenant_risk"),
                        "Inadimplencia relevante ou concentracao em CRIs/inquilinos", threshold),
                readNoulItem(answers.path("regulatory_or_provision_risk"),
                        "Risco regulatorio, concessao ou provisao extraordinaria", threshold),
                readNoulItem(answers.path("dilution_or_nonrecurring_dy"),
                        "Diluicao recorrente ou dividendo nao recorrente no DY", threshold),
                docName == null ? "PDF enviado" : docName,
                model,
                LocalDate.now().toString()
        );
    }

    private static QualitativeRedFlags.RedFlagItem readNoulItem(JsonNode node, String label, double threshold) {
        double noul = clamp01(node.path("noul").asDouble(0.0));
        double conf = clamp01(node.path("confidence").asDouble(Math.max(noul, 1.0 - noul)));
        return new QualitativeRedFlags.RedFlagItem(label, noul, conf, noul >= threshold);
    }

    private static double clamp01(double v) {
        if (Double.isNaN(v)) return 0.0;
        return Math.max(0.0, Math.min(1.0, v));
    }

    public static Map<String, Object> buildExtractedFundamentalsSchema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("ticker", Map.of("type", "string", "description", "Codigo B3 do ativo (ex: HGLG11, BBAS3)"));
        props.put("name", Map.of("type", "string", "description", "Nome da empresa ou fundo imobiliario"));
        props.put("assetClass", Map.of("type", "string", "enum", List.of("ACAO", "FII_TIJOLO", "FII_PAPEL")));
        props.put("sector", Map.of("type", "string", "description", "Setor economico ou segmento do FII"));
        props.put("currentPrice", Map.of("type", "number", "description", "Cotacao de mercado em R$"));
        props.put("bookValuePerShare", Map.of("type", "number", "description", "Valor patrimonial por acao/cota em R$"));
        props.put("pvp", Map.of("type", "number", "description", "Multiplo P/VP (ex: 0.92)"));
        props.put("dividendYield12m", Map.of("type", "number", "description", "DY 12 meses em decimal (ex: 0.115 para 11,5%)"));
        props.put("dailyLiquidity", Map.of("type", "number", "description", "Liquidez media diaria em R$"));
        props.put("vacancyRate", Map.of("type", "number", "description", "Vacancia fisica/financeira em decimal (ex: 0.04)"));
        props.put("largestTenantShare", Map.of("type", "number", "description", "Participacao do maior inquilino/devedor em decimal"));
        props.put("netDebtToEbitda", Map.of("type", "number", "description", "Divida Liquida / EBITDA (ex: 2.3)"));
        props.put("roe", Map.of("type", "number", "description", "ROE em decimal (ex: 0.18 para 18%)"));
        props.put("payoutRatio", Map.of("type", "number", "description", "Payout em decimal (ex: 0.65)"));
        props.put("summary", Map.of("type", "string", "description", "Resumo objetivo dos principais pontos do documento"));

        return Map.of(
                "type", "object",
                "properties", props,
                "required", List.of(
                        "ticker", "name", "assetClass", "sector", "currentPrice", "bookValuePerShare",
                        "pvp", "dividendYield12m", "dailyLiquidity", "vacancyRate", "largestTenantShare",
                        "netDebtToEbitda", "roe", "payoutRatio", "summary"
                )
        );
    }
}
