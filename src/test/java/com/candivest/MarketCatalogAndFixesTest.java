package com.candivest;

import com.candivest.application.AuthService;
import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.RuleStatus;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.rule.DividendPredictabilityRule;
import com.candivest.domain.rule.QualityRule;
import com.candivest.domain.rule.SolvencyBlockerRule;
import com.candivest.domain.rule.ValuationRule;
import com.candivest.domain.service.ThesisEngine;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.persistence.DatabaseMigrationService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.notNullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:sqlite:file:candivest_catalog_test?mode=memory&cache=shared",
        "candivest.market.enabled=false",
        "candivest.ai.api-key=",
        "candivest.ai.local-config-file="
})
class MarketCatalogAndFixesTest {

    @Autowired
    private MockMvc mockMvc;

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
        return res.getResponse().getCookie(AuthService.SESSION_COOKIE_NAME);
    }

    @Test
    void deveFiltrarOportunidadesSincronizarCatalogoEConectarAporteRendaFixa() throws Exception {
        Cookie session = loginDemoUser();

        mockMvc.perform(post("/api/mercado/sincronizar").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.totalCatalogo", greaterThan(25)))
                .andExpect(jsonPath("$.totaisPorClasse.TESOURO_SELIC").value(5))
                .andExpect(jsonPath("$.totaisPorClasse.RENDA_FIXA").value(6))
                .andExpect(jsonPath("$.totaisPorClasse.FUNDO").value(4))
                .andExpect(jsonPath("$.totaisPorClasse.ETF", greaterThan(10)));

        mockMvc.perform(get("/api/oportunidades").cookie(session)
                        .param("tiposAtivo", "TESOURO_SELIC,RENDA_FIXA")
                        .param("vereditos", "COMPRAR")
                        .param("ordenarPor", "RENTABILIDADE")
                        .param("limite", "10")
                        .param("pagina", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalFiltrado", greaterThan(5)))
                .andExpect(jsonPath("$.totaisPorClasse.TESOURO_SELIC").value(5))
                .andExpect(jsonPath("$.totaisPorVeredito.COMPRAR", greaterThan(10)))
                .andExpect(jsonPath("$.items[0].rentabilidadeAnualPct", greaterThan(10.0)));

        mockMvc.perform(get("/api/aporte/sugestao").cookie(session)
                        .param("valor", "5000")
                        .param("tiposAtivo", "RENDA_FIXA")
                        .param("qtdOpcoes", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRetornado").value(5))
                .andExpect(jsonPath("$.totalDistribuido").value(5000.0))
                .andExpect(jsonPath("$.sugestoes[0].tipoAtivo").value("RENDA_FIXA"));
    }

    @Test
    void deveRetornarCdiETetoAjustadoCdiNoEndpointDeDetalhe() throws Exception {
        Cookie session = loginDemoUser();

        mockMvc.perform(get("/api/assets/BBAS3").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cdiPct").value(13.65))
                .andExpect(jsonPath("$.tetoAjustadoCdi", notNullValue()))
                .andExpect(jsonPath("$.evaluation.cdiPct").value(13.65))
                .andExpect(jsonPath("$.evaluation.tetoAjustadoCdi", notNullValue()));
    }

    @Test
    void deveDesprenderZeIaDoFocoDaTelaQuandoPerguntarOpcoesGerais() throws Exception {
        Cookie session = loginDemoUser();

        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"opcoes boas de acoes hoje\",\"ticker\":\"TGMA3\",\"sessionId\":\"sess-foco\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contextTicker").value("APORTE"))
                .andExpect(jsonPath("$.toolsUsed[0]").value("sugerir_aporte"));

        mockMvc.perform(post("/api/portfolio/ai-chat")
                        .cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"onde investir em renda fixa hoje?\",\"ticker\":\"TGMA3\",\"sessionId\":\"sess-foco-rf\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contextTicker").value("APORTE"))
                .andExpect(jsonPath("$.toolsUsed[0]").value("sugerir_aporte"));
    }

    @Test
    void deveTratarEmpresaEmPrejuizoSemCaidaEmConsultaAoVivoEMostrarMotivoIndisponibilidade() {
        ThesisConfig config = new ThesisConfig(
                new ThesisConfig.Macro(0.0739, 0.1375, 0.0482, 1000.0),
                new ThesisConfig.Pesos(30, 25, 25, 20),
                new ThesisConfig.Acoes(0.06, 0.15, 0.20, 0.12, 0.15, 2.0, 3.0, 3.5, 1.5, 0.40, 0.85, 3, 4.15),
                new ThesisConfig.Fiis(1.05, 1.02, 0.020, 0.025, 1_000_000.0, 0.15, 0.30),
                new ThesisConfig.Semaforo(70, 65, 50),
                new ThesisConfig.Carteira(0.15, 0.30)
        );
        ValuationRule valuation = new ValuationRule();
        ThesisEngine engine = new ThesisEngine(
                List.of(new SolvencyBlockerRule(), valuation, new QualityRule(), new DividendPredictabilityRule()),
                valuation,
                config
        );

        AssetFundamentals brkm5 = new AssetFundamentals(
                "BRKM5", "Braskem", AssetType.ACAO, "Quimicos", false, true, true,
                14.50, 5.20, -4.80, 0.0, 0.0, -0.45, 0.0,
                6.20, 1.10, 0.0, false, true, false, false,
                0, 0.0, 45_000_000.0, 0.0, 0.0, 0.10,
                "", "", "Fundamentus/B3", "2026-12-29", Set.of()
        );

        ThesisEvaluation eval = engine.evaluate(brkm5, new BigDecimal("14.50"));

        assertThat(eval.cdiPct()).isEqualByComparingTo("13.65");
        assertThat(eval.tetoAjustadoCdi()).isNull();
        assertThat(eval.motivoIndisponibilidade())
                .contains("Sem dividendos nos ultimos 12m")
                .contains("LPA negativo");
        assertThat(eval.rules().get(2).concept()).doesNotContain("Consulta Ao Vivo");
        assertThat(eval.rules().get(2).status()).isEqualTo(RuleStatus.ALERTA);
    }

    @Test
    void deveParsearTabelasFundamentusECalcularDivLiqEbitdaExata() {
        Double dle = B3MarketDataClient.computeDivLiqEbitdaFromRatios(6.0, 9.0, 6.0);
        assertThat(dle).isNotNull().isCloseTo(2.0, within(0.001));

        String stockHtml = """
                <tbody>
                  <tr>
                    <td><a href="detalhes.php?papel=TGMA3">TGMA3</a></td>
                    <td>32,50</td><td>10,20</td><td>2,10</td><td>1,40</td><td>8,50%</td>
                    <td>1,10</td><td>4,50</td><td>7,00</td><td>-2,10</td><td>7,50</td><td>6,00</td>
                    <td>24,0%</td><td>15,0%</td><td>11,0%</td><td>2,10</td><td>18,0%</td><td>21,50%</td>
                    <td>12.500.000,00</td><td>980.000.000,00</td><td>0,35</td><td>12,0%</td>
                  </tr>
                </tbody>
                """;
        var stocks = B3MarketDataClient.parseFundamentusStocksHtml(stockHtml);
        assertThat(stocks).hasSize(1);
        assertThat(stocks.get(0).ticker()).isEqualTo("TGMA3");
        assertThat(stocks.get(0).price()).isCloseTo(32.50, within(0.01));
        assertThat(stocks.get(0).dy()).isCloseTo(0.085, within(0.0001));
        assertThat(stocks.get(0).roe()).isCloseTo(0.215, within(0.0001));
        assertThat(stocks.get(0).liquidity2m()).isCloseTo(12_500_000.0, within(1.0));

        String fiiHtml = """
                <tbody>
                  <tr>
                    <td><a href="detalhes.php?papel=HGLG11">HGLG11</a></td>
                    <td>Logistica</td><td>155,00</td><td>8,90%</td><td>9,20%</td><td>0,96</td>
                    <td>5.200.000.000</td><td>15.000.000</td><td>24</td><td>3.200,00</td><td>25,00</td><td>8,5%</td><td>3,2%</td>
                  </tr>
                </tbody>
                """;
        var fiis = B3MarketDataClient.parseFundamentusFiisHtml(fiiHtml);
        assertThat(fiis).hasSize(1);
        assertThat(fiis.get(0).ticker()).isEqualTo("HGLG11");
        assertThat(fiis.get(0).pvp()).isCloseTo(0.96, within(0.001));
        assertThat(fiis.get(0).dy()).isCloseTo(0.092, within(0.0001));
    }
}
