package com.candivest;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;

import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:sqlite:file:candivest_test?mode=memory&cache=shared",
        "candivest.market.enabled=false",
        "candivest.ai.api-key=",
        "candivest.ai.local-config-file="
})
class CandivestApiIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void deveRetornarCarteiraRadarDeOportunidadesEDetalhesOffline() throws Exception {
        mockMvc.perform(get("/api/portfolio").param("aporte", "1000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assets.length()").value(6))
                .andExpect(jsonPath("$.ntnbRealRatePct").value(7.39))
                .andExpect(jsonPath("$.assets[?(@.ticker=='TAEE11')].evaluation.verdict").value("EVITAR"))
                .andExpect(jsonPath("$.assets[?(@.ticker=='WEGE3')].evaluation.verdict").value("CARO"))
                .andExpect(jsonPath("$.assets[?(@.ticker=='MXRF11')].evaluation.verdict").value("COMPRAR"));

        mockMvc.perform(get("/api/opportunities/now"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvedCount").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));

        mockMvc.perform(get("/api/assets/BBAS3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("BBAS3"))
                .andExpect(jsonPath("$.priceHistory").isArray())
                .andExpect(jsonPath("$.dividendHistory").isArray())
                .andExpect(jsonPath("$.evaluation.rules.length()").value(4));

        mockMvc.perform(get("/api/portfolio/sql-insights"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6));
    }

    @Test
    void deveExecutarFallbackDeterministicoEmAiExplainESimulacaoNoAiChatSemApiKey() throws Exception {
        mockMvc.perform(post("/api/portfolio/ai-explain"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.report", containsString("Parecer Executivo")))
                .andExpect(jsonPath("$.engineMode", containsString("Fallback Deterministico")));

        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"E se a NTN-B cair para 6,5% e eu aportar R$ 1.500?\",\"ticker\":null,\"sessionId\":\"sess-sim\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contextTicker").value("SIMULACAO"))
                .andExpect(jsonPath("$.toolsUsed[0]").value("simulate_thesis_scenario"))
                .andExpect(jsonPath("$.answer", containsString("6,50%")))
                .andExpect(jsonPath("$.answer", containsString("1500,00")));
    }

    @Test
    void deveManterConversaFluidaMultiTurnoSemRepetirQuandoPedirOutrasOpcoes() throws Exception {
        // Turno 1: usuario pede indicacoes iniciais
        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Quais opcoes boas para comprar hoje?\",\"ticker\":null,\"sessionId\":\"sess-fluida\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer", containsString("MXRF11")))
                .andExpect(jsonPath("$.answer", containsString("KNCR11")));

        // Turno 2: usuario pede "me da outras opces" (com erro de digitacao real) -> nao pode repetir Parecer Executivo nem MXRF11/KNCR11
        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"me da outras opces\",\"ticker\":null,\"sessionId\":\"sess-fluida\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer", not(containsString("Parecer Executivo"))))
                .andExpect(jsonPath("$.answer", not(containsString("• **MXRF11**"))))
                .andExpect(jsonPath("$.answer", anyOf(containsString("HGLG11"), containsString("BBAS3"))));

        // Turno 3: follow-up sem citar ticker ("qual delas paga mais dividendo?") -> resolve contexto do turno anterior
        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"qual delas paga mais dividendo?\",\"ticker\":null,\"sessionId\":\"sess-fluida\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer", not(containsString("Parecer Executivo"))))
                .andExpect(jsonPath("$.answer", containsString("Comparando lado a lado")));
    }

    @Test
    void deveExtrairRascunhoDePdfAuditandoRedFlagsESalvarAposConfirmacaoHumana() throws Exception {
        byte[] fakePdf = "%PDF-1.4 Relatorio HGLG11 sem inadimplencia relevante mas com provisao pontual".getBytes(StandardCharsets.ISO_8859_1);
        MockMultipartFile file = new MockMultipartFile("file", "informe-HGLG11.pdf", "application/pdf", fakePdf);

        mockMvc.perform(multipart("/api/fundamentals/extract-pdf").file(file))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.extracted.ticker").value("HGLG11"))
                .andExpect(jsonPath("$.redFlags.regulatoryOrProvisionRisk.triggered").value(true));

        String confirmJson = """
                {
                  "extracted": {
                    "ticker": "HGLG11",
                    "name": "Patria Log FII",
                    "assetClass": "FII_TIJOLO",
                    "sector": "FII Logistica",
                    "currentPrice": 140.00,
                    "bookValuePerShare": 166.91,
                    "pvp": 0.84,
                    "dividendYield12m": 0.098,
                    "dailyLiquidity": 17500000.0,
                    "vacancyRate": 0.025,
                    "largestTenantShare": 0.12,
                    "netDebtToEbitda": 0.0,
                    "roe": 0.0,
                    "payoutRatio": 0.95,
                    "summary": "Informe revisado e confirmado."
                  },
                  "redFlags": {
                    "ticker": "HGLG11",
                    "creditOrTenantRisk": {"label": "Credito", "noulProbability": 0.08, "confidence": 0.92, "triggered": false},
                    "regulatoryOrProvisionRisk": {"label": "Regulatorio", "noulProbability": 0.65, "confidence": 0.65, "triggered": true},
                    "dilutionOrNonRecurringDy": {"label": "Diluicao", "noulProbability": 0.04, "confidence": 0.96, "triggered": false},
                    "sourceDocument": "informe-HGLG11.pdf",
                    "model": "gemini-decision-2",
                    "evaluatedAt": "2026-12-22"
                  }
                }
                """;

        mockMvc.perform(post("/api/fundamentals/confirm")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("HGLG11"));

        mockMvc.perform(get("/api/assets/HGLG11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qualitativeRedFlags.model").value("gemini-decision-2"))
                .andExpect(jsonPath("$.qualitativeRedFlags.regulatoryOrProvisionRisk.triggered").value(true));
    }
}
