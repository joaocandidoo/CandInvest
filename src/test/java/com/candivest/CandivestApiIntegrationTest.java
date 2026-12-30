package com.candivest;

import com.candivest.application.AuthService;
import com.candivest.infrastructure.persistence.DatabaseMigrationService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.anyOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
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

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private Cookie loginDemoUser() throws Exception {
        String payload = String.format(
                "{\"login\":\"%s\",\"password\":\"%s\"}",
                DatabaseMigrationService.DEFAULT_DEMO_LOGIN,
                DatabaseMigrationService.DEFAULT_DEMO_PASS
        );
        MvcResult res = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        Cookie cookie = res.getResponse().getCookie(AuthService.SESSION_COOKIE_NAME);
        assertThat(cookie).isNotNull();
        return cookie;
    }

    @Test
    void deveExigirAutenticacaoNasRotasProtegidasDaCarteira() throws Exception {
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(false));

        mockMvc.perform(get("/api/portfolio"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value("NAO_AUTENTICADO"));
    }

    @Test
    void deveRetornarCarteiraRadarDeOportunidadesEDetalhesOffline() throws Exception {
        Cookie session = loginDemoUser();

        mockMvc.perform(get("/api/portfolio").cookie(session).param("aporte", "1000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assets.length()").value(6))
                .andExpect(jsonPath("$.ntnbRealRatePct").value(7.39))
                .andExpect(jsonPath("$.assets[?(@.ticker=='TAEE11')].evaluation.verdict").value("EVITAR"))
                .andExpect(jsonPath("$.assets[?(@.ticker=='WEGE3')].evaluation.verdict").value("CARO"))
                .andExpect(jsonPath("$.assets[?(@.ticker=='MXRF11')].evaluation.verdict").value("COMPRAR"));

        mockMvc.perform(get("/api/opportunities/now").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.approvedCount").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));

        mockMvc.perform(get("/api/assets/BBAS3").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("BBAS3"))
                .andExpect(jsonPath("$.priceHistory").isArray())
                .andExpect(jsonPath("$.dividendHistory").isArray())
                .andExpect(jsonPath("$.evaluation.rules.length()").value(4));

        mockMvc.perform(get("/api/portfolio/sql-insights").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6));
    }

    @Test
    void deveCadastrarNovoUsuarioComHashBcryptIsolarCarteiraAdicionarAtivoSimularAporteEConversarComZeIa() throws Exception {
        // 1. Cadastro de novo usuario
        MvcResult regRes = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Marina Prado\",\"login\":\"marina@wealth.com\",\"password\":\"SenhaForte2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andExpect(jsonPath("$.user.name").value("Marina Prado"))
                .andReturn();

        // Verifica no SQLite que a senha esta criptografada com BCrypt e nunca em texto puro
        String storedHash = jdbcTemplate.queryForObject(
                "SELECT password_hash FROM users WHERE login = ?",
                String.class,
                "marina@wealth.com"
        );
        assertThat(storedHash).isNotNull().startsWith("$2a$").doesNotContain("SenhaForte2026");

        Cookie regCookie = regRes.getResponse().getCookie(AuthService.SESSION_COOKIE_NAME);
        assertThat(regCookie).isNotNull();

        // 2. Logout invalida a sessao anterior
        mockMvc.perform(post("/api/auth/logout").cookie(regCookie))
                .andExpect(status().isOk());
        mockMvc.perform(get("/api/portfolio").cookie(regCookie))
                .andExpect(status().isUnauthorized());

        // 3. Login com as novas credenciais
        MvcResult loginRes = mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"login\":\"marina@wealth.com\",\"password\":\"SenhaForte2026\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.authenticated").value(true))
                .andReturn();
        Cookie marinaCookie = loginRes.getResponse().getCookie(AuthService.SESSION_COOKIE_NAME);
        assertThat(marinaCookie).isNotNull();

        // 4. Carteira da Marina nasce isolada e vazia (0 ativos), enquanto usuario demo continua com 6 ativos
        mockMvc.perform(get("/api/portfolio").cookie(marinaCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assets.length()").value(0));

        // 5. Adicao simples em 1 passo (MXRF11 e PETR4)
        mockMvc.perform(post("/api/portfolio/quick-add")
                        .cookie(marinaCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticker\":\"MXRF11\",\"quantity\":200,\"averagePrice\":8.50,\"replacePosition\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("MXRF11"))
                .andExpect(jsonPath("$.verdict").value("COMPRAR"));

        mockMvc.perform(post("/api/portfolio/quick-add")
                        .cookie(marinaCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ticker\":\"PETR4\",\"quantity\":50,\"averagePrice\":35.40,\"replacePosition\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("PETR4"))
                .andExpect(jsonPath("$.quantity").value(50.0));

        // 6. Pre-visualizacao e confirmacao da Importacao Simplificada
        String customSheet = "Produto;Quantidade;Preço\nKNCR11 - KINEA RENDIMENTOS;10;R$ 101,00\n";
        MockMultipartFile sheetFile = new MockMultipartFile(
                "file", "extrato-corretora.csv", "text/csv", customSheet.getBytes(StandardCharsets.UTF_8)
        );
        MvcResult previewRes = mockMvc.perform(multipart("/api/portfolio/import-preview")
                        .file(sheetFile)
                        .cookie(marinaCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRowsParsed").value(1))
                .andExpect(jsonPath("$.items[0].ticker").value("KNCR11"))
                .andReturn();

        String previewJson = previewRes.getResponse().getContentAsString(StandardCharsets.UTF_8);
        String itemsArrayJson = previewJson.substring(previewJson.indexOf("\"items\":") + 8, previewJson.length() - 1);

        mockMvc.perform(post("/api/portfolio/import-confirm")
                        .cookie(marinaCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"sourceName\":\"extrato-corretora.csv\",\"items\":" + itemsArrayJson + "}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.insertedRows").value(1));

        // 7. Simulacao de aporte de R$ 2.000,00 na carteira de 3 ativos da Marina
        mockMvc.perform(get("/api/portfolio").cookie(marinaCookie).param("aporte", "2000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assets.length()").value(3))
                .andExpect(jsonPath("$.plannedContribution").value(2000.0))
                .andExpect(jsonPath("$.assets[?(@.ticker=='MXRF11')].suggestedContribution").exists())
                .andExpect(jsonPath("$.totalInvested", greaterThan(3000.0)));

        // Confirma que a carteira original do usuario demo permaneceu 100% intacta com seus 6 ativos
        Cookie demoCookie = loginDemoUser();
        mockMvc.perform(get("/api/portfolio").cookie(demoCookie))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.assets.length()").value(6));

        // 8. Chat com o Ze IA autenticado na conta da Marina
        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .cookie(marinaCookie)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Oi, quem e voce?\",\"ticker\":null,\"sessionId\":\"sess-marina\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer", containsString("Ze IA")));
    }

    @Test
    void deveExecutarFallbackDeterministicoEmAiExplainESimulacaoNoAiChatSemApiKey() throws Exception {
        Cookie session = loginDemoUser();

        mockMvc.perform(post("/api/portfolio/ai-explain").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.report", containsString("Parecer Executivo")))
                .andExpect(jsonPath("$.engineMode", containsString("Fallback Deterministico")));

        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .cookie(session)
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
        Cookie session = loginDemoUser();

        // Turno 1: usuario pede indicacoes iniciais
        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"Quais opcoes boas para comprar hoje?\",\"ticker\":null,\"sessionId\":\"sess-fluida\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer", containsString("MXRF11")))
                .andExpect(jsonPath("$.answer", containsString("KNCR11")));

        // Turno 2: usuario pede "me da outras opces" -> nao pode repetir Parecer Executivo nem MXRF11/KNCR11 nem listar AGUARDAR/CARO/EVITAR
        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"me da outras opces\",\"ticker\":null,\"sessionId\":\"sess-fluida\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer", not(containsString("Parecer Executivo"))))
                .andExpect(jsonPath("$.answer", not(containsString("• **MXRF11**"))))
                .andExpect(jsonPath("$.answer", not(containsString("AGUARDAR"))))
                .andExpect(jsonPath("$.answer", not(containsString("R$ 0,00"))));

        // Turno 3: follow-up sem citar ticker ("qual delas paga mais dividendo?")
        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"qual delas paga mais dividendo?\",\"ticker\":null,\"sessionId\":\"sess-fluida\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer", not(containsString("Parecer Executivo"))))
                .andExpect(jsonPath("$.answer", containsString("Comparando lado a lado")));
    }

    @Test
    void deveExtrairRascunhoDePdfAuditandoRedFlagsESalvarAposConfirmacaoHumana() throws Exception {
        Cookie session = loginDemoUser();

        byte[] fakePdf = "%PDF-1.4 Relatorio HGLG11 sem inadimplencia relevante mas com provisao pontual".getBytes(StandardCharsets.ISO_8859_1);
        MockMultipartFile file = new MockMultipartFile("file", "informe-HGLG11.pdf", "application/pdf", fakePdf);

        mockMvc.perform(multipart("/api/fundamentals/extract-pdf").file(file).cookie(session))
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
                        .cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(confirmJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("HGLG11"));

        mockMvc.perform(get("/api/assets/HGLG11").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.qualitativeRedFlags.model").value("gemini-decision-2"))
                .andExpect(jsonPath("$.qualitativeRedFlags.regulatoryOrProvisionRisk.triggered").value(true));
    }
}
