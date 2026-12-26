package com.candivest;

import com.candivest.application.PrivacySanitizer;
import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.ExtractedFundamentals;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.domain.model.QualitativeRedFlags;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.Verdict;
import com.candivest.infrastructure.ai.AiCacheRepository;
import com.candivest.infrastructure.ai.GeminiApiClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AiCacheAndParsingTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void deveSalvarRespeitarTtlEExpirarCacheNoSqlite() {
        SingleConnectionDataSource ds = new SingleConnectionDataSource("jdbc:sqlite::memory:", true);
        try {
            JdbcTemplate jdbc = new JdbcTemplate(ds);
            jdbc.execute("""
                    CREATE TABLE ai_cache (
                        cache_key TEXT PRIMARY KEY,
                        operation TEXT NOT NULL,
                        model TEXT NOT NULL,
                        response_json TEXT NOT NULL,
                        created_at TEXT NOT NULL,
                        expires_at TEXT NOT NULL
                    )
                    """);

            AiCacheRepository repo = new AiCacheRepository(jdbc);
            String key = AiCacheRepository.sha256Key("EXPLAIN", "gemini-helium", "{\"hhi\":0.16}");
            Instant t0 = Instant.parse("2026-12-22T12:00:00Z");

            repo.save(key, "EXPLAIN", "gemini-helium", "Parecer em cache", t0, Duration.ofHours(24));

            assertThat(repo.findValid(key, t0.plus(Duration.ofHours(12)))).contains("Parecer em cache");
            assertThat(repo.findValid(key, t0.plus(Duration.ofHours(25)))).isEmpty();
        } finally {
            ds.destroy();
        }
    }

    @Test
    void deveFazerParsingDeStructuredOutputEFunctionCallDaInteractionsApi() throws Exception {
        String interactionJson = """
                {
                  "id": "inter_abc123",
                  "status": "completed",
                  "steps": [
                    {
                      "type": "thought",
                      "signature": "sig_1",
                      "summary": "Lendo tabela do PDF"
                    },
                    {
                      "type": "model_output",
                      "content": [
                        {
                          "type": "text",
                          "text": "{\\"ticker\\":\\"KNCR11\\",\\"name\\":\\"Kinea Rendimentos\\",\\"assetClass\\":\\"FII_PAPEL\\",\\"sector\\":\\"Recebiveis\\",\\"currentPrice\\":102.3,\\"bookValuePerShare\\":102.19,\\"pvp\\":1.0,\\"dividendYield12m\\":0.1327,\\"dailyLiquidity\\":22400000,\\"vacancyRate\\":0.0,\\"largestTenantShare\\":0.048,\\"netDebtToEbitda\\":0.0,\\"roe\\":0.0,\\"payoutRatio\\":0.95,\\"summary\\":\\"Carteira high grade CDI\\"}"
                        }
                      ]
                    }
                  ]
                }
                """;

        GeminiApiClient.InteractionResult res = GeminiApiClient.parseInteractionResponse(mapper, interactionJson);
        assertThat(res.id()).isEqualTo("inter_abc123");
        assertThat(res.functionCalls()).isEmpty();

        ExtractedFundamentals ext = GeminiApiClient.parseExtractedFundamentals(mapper, res.outputText()).orElseThrow();
        assertThat(ext.ticker()).isEqualTo("KNCR11");
        assertThat(ext.dividendYield12m()).isEqualTo(0.1327);

        String toolCallJson = """
                {
                  "id": "inter_tool_1",
                  "status": "requires_action",
                  "steps": [
                    {
                      "type": "function_call",
                      "id": "call_99",
                      "name": "simulate_thesis_scenario",
                      "arguments": {"ntnb_real_pct": 6.5, "monthly_contribution": 1500}
                    }
                  ]
                }
                """;

        GeminiApiClient.InteractionResult toolRes = GeminiApiClient.parseInteractionResponse(mapper, toolCallJson);
        assertThat(toolRes.functionCalls()).hasSize(1);
        assertThat(toolRes.functionCalls().get(0).name()).isEqualTo("simulate_thesis_scenario");
        assertThat(toolRes.functionCalls().get(0).arguments().get("ntnb_real_pct").asDouble()).isEqualTo(6.5);
    }

    @Test
    void deveFazerParsingDeProbabilidadesNoulDaDecisionsApiNoIntervaloCompleto0a1() throws Exception {
        String decisionsJson = """
                {
                  "answers": {
                    "credit_or_tenant_risk": { "type": "noul", "noul": 0.003, "confidence": 0.997 },
                    "regulatory_or_provision_risk": { "type": "noul", "noul": 0.994, "confidence": 0.994 },
                    "dilution_or_nonrecurring_dy": { "type": "noul", "noul": 0.42, "confidence": 0.58 }
                  },
                  "usage": { "total_input_tokens": 512, "total_output_tokens": 0 }
                }
                """;

        QualitativeRedFlags flags = GeminiApiClient.parseDecisionsRedFlags(
                mapper, decisionsJson, "TAEE11", "release-3t26.pdf", "gemini-decision-2", 0.50
        );

        assertThat(flags.creditOrTenantRisk().noulProbability()).isEqualTo(0.003);
        assertThat(flags.creditOrTenantRisk().triggered()).isFalse();
        assertThat(flags.regulatoryOrProvisionRisk().noulProbability()).isEqualTo(0.994);
        assertThat(flags.regulatoryOrProvisionRisk().triggered()).isTrue();
    }

    @Test
    void deveRemoverDadosPessoaisESaldosDoPayloadPublicoDaIa() {
        PrivacySanitizer sanitizer = new PrivacySanitizer();
        String dirty = "Meu CPF 123.456.789-00, conta 99887-1 e email joao@teste.com — analisa BBAS3?";
        String clean = sanitizer.sanitizeText(dirty);

        assertThat(clean).doesNotContain("123.456.789-00", "99887-1", "joao@teste.com");
        assertThat(clean).contains("BBAS3");

        ThesisConfig cfg = new ThesisConfig(
                new ThesisConfig.Macro(0.0739, 0.1375, 0.0482, 1000),
                new ThesisConfig.Pesos(30, 25, 25, 20),
                new ThesisConfig.Acoes(0.06, 0.15, 0.20, 0.12, 0.15, 2, 3, 3.5, 1.5, 0.4, 0.85, 3, 4.15),
                new ThesisConfig.Fiis(1.05, 1.02, 0.02, 0.025, 1_000_000, 0.15, 0.30),
                new ThesisConfig.Semaforo(70, 65, 50),
                new ThesisConfig.Carteira(0.15, 0.30)
        );
        ThesisEvaluation ev = new ThesisEvaluation(
                Verdict.COMPRAR, 92, false, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ZERO,
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.valueOf(2), "Ok", "Detalhe", List.of()
        );
        AssetReport report = new AssetReport(
                "MXRF11", "Maxi Renda", AssetType.FII_PAPEL, "FII",
                new BigDecimal("180"), new BigDecimal("9.10"), new BigDecimal("8.55"), "Bigdata",
                new BigDecimal("1638"), new BigDecimal("1539"), new BigDecimal("-99"), new BigDecimal("-6"),
                new BigDecimal("13"), new BigDecimal("18.1"), new BigDecimal("17.0"), new BigDecimal("500"),
                "", "", "Bigdata", ev
        );
        PortfolioSummary summary = new PortfolioSummary(
                new BigDecimal("8912"), new BigDecimal("8489"), new BigDecimal("-423"), new BigDecimal("-4.7"),
                new BigDecimal("808"), new BigDecimal("67"), new BigDecimal("9.5"), new BigDecimal("-9.1"),
                new BigDecimal("0.16"), new BigDecimal("5.9"), new BigDecimal("1000"),
                7.39, 13.75, 4.82, Map.of("Acoes", new BigDecimal("46.5")), List.of(), List.of(report)
        );

        Map<String, Object> payload = sanitizer.toPublicPortfolioContext(summary, cfg);
        String serialized = payload.toString();
        assertThat(serialized).contains("MXRF11", "weightPct=18.1");
        assertThat(serialized).doesNotContain("totalInvested", "8912", "quantity");
    }
}
