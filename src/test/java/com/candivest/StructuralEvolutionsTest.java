package com.candivest;

import com.candivest.application.AuthService;
import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.Verdict;
import com.candivest.domain.rule.DividendPredictabilityRule;
import com.candivest.domain.rule.QualityRule;
import com.candivest.domain.rule.SolvencyBlockerRule;
import com.candivest.domain.rule.ValuationRule;
import com.candivest.domain.service.ThesisEngine;
import com.candivest.infrastructure.market.GlobalAssetUniverse;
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
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThan;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:sqlite:file:candivest_evolutions_test?mode=memory&cache=shared",
        "candivest.market.enabled=false",
        "candivest.ai.api-key=",
        "candivest.ai.local-config-file="
})
class StructuralEvolutionsTest {

    @Autowired
    private MockMvc mockMvc;

    private Cookie registerUser(String login) throws Exception {
        String payload = String.format("{\"name\":\"Teste Evol\",\"login\":\"%s\",\"password\":\"Senha12345\"}", login);
        MvcResult res = mockMvc.perform(post("/api/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isOk())
                .andReturn();
        return res.getResponse().getCookie(AuthService.SESSION_COOKIE_NAME);
    }

    private Cookie loginDemo() throws Exception {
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
    void pilar1_cotacaoRapidaECadastroEmLoteAtomico() throws Exception {
        Cookie session = registerUser("pilar1@candinvest.com");

        // Consulta rapida BRL (B3) e USD (Global)
        mockMvc.perform(get("/api/mercado/cotacao-rapida").cookie(session).param("ticker", "BBAS3"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("BBAS3"))
                .andExpect(jsonPath("$.tipoAtivo").value("ACAO"))
                .andExpect(jsonPath("$.moeda").value("BRL"))
                .andExpect(jsonPath("$.price", greaterThan(0.0)));

        mockMvc.perform(get("/api/mercado/cotacao-rapida").cookie(session).param("ticker", "AAPL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("AAPL"))
                .andExpect(jsonPath("$.tipoAtivo").value("GLOBAL"))
                .andExpect(jsonPath("$.moeda").value("USD"))
                .andExpect(jsonPath("$.price", greaterThan(0.0)));

        // Lote com 1 item invalido deve fazer rollback (nenhum gravado)
        String invalidBatch = """
                [
                  {"ticker":"BBAS3","quantidade":10,"precoMedio":15.00,"dataOperacao":"2026-10-01","moeda":"BRL"},
                  {"ticker":"INVALIDO$$","quantidade":5,"precoMedio":10.00,"dataOperacao":"2026-10-01","moeda":"BRL"}
                ]
                """;
        mockMvc.perform(post("/api/carteira/lote").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON).content(invalidBatch))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/carteira/atividade").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));

        // Lote valido persiste todos em uma unica transacao
        String validBatch = """
                [
                  {"ticker":"BBAS3","quantidade":100,"precoMedio":14.50,"dataOperacao":"2026-10-01","moeda":"BRL"},
                  {"ticker":"MXRF11","quantidade":200,"precoMedio":8.50,"dataOperacao":"2026-10-02","moeda":"BRL"},
                  {"ticker":"AAPL","quantidade":5,"precoMedio":220.00,"dataOperacao":"2026-10-03","moeda":"USD"}
                ]
                """;
        mockMvc.perform(post("/api/carteira/lote").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON).content(validBatch))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andExpect(jsonPath("$.totalRegistrados").value(3));

        mockMvc.perform(get("/api/carteira/atividade").cookie(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(3));
    }

    @Test
    void pilar2_historico5AnosEvolucaoEAgendaDeProventos() throws Exception {
        Cookie session = loginDemo();

        // Periodos filtram do cache SQLite de 5 anos
        MvcResult r7d = mockMvc.perform(get("/api/assets/BBAS3").cookie(session).param("periodo", "7D"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.periodo").value("7D"))
                .andExpect(jsonPath("$.moeda").value("BRL"))
                .andReturn();

        mockMvc.perform(get("/api/assets/BBAS3").cookie(session).param("periodo", "1M"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.periodo").value("1M"))
                .andExpect(jsonPath("$.priceHistory.length()", greaterThan(15)));

        mockMvc.perform(get("/api/assets/BBAS3").cookie(session).param("periodo", "5A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.periodo").value("5A"))
                .andExpect(jsonPath("$.priceHistory.length()", greaterThan(200)));

        assertThat(r7d.getResponse().getContentAsString()).contains("BBAS3");

        mockMvc.perform(get("/api/carteira/evolucao").cookie(session).param("periodo", "1A").param("moeda", "BRL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.periodo").value("1A"))
                .andExpect(jsonPath("$.moeda").value("BRL"))
                .andExpect(jsonPath("$.serie.length()", greaterThan(10)))
                .andExpect(jsonPath("$.patrimonioAtual", greaterThan(0.0)));

        mockMvc.perform(get("/api/carteira/evolucao").cookie(session).param("periodo", "1A").param("moeda", "USD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moeda").value("USD"))
                .andExpect(jsonPath("$.fxRateUsdBrl", greaterThan(1.0)));

        mockMvc.perform(get("/api/carteira/proventos-agenda").cookie(session).param("moeda", "BRL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.yieldOnCost12mPct", greaterThan(0.0)))
                .andExpect(jsonPath("$.proximosProventos").isArray())
                .andExpect(jsonPath("$.historicoRecebidos").isArray())
                .andExpect(jsonPath("$.porAtivo").isArray());
    }

    @Test
    void pilar3_livroRazaoEIsentometroDe20Mil() throws Exception {
        Cookie session = registerUser("pilar3@candinvest.com");

        // Compra acoes
        mockMvc.perform(post("/api/carteira/operacoes").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ticker":"PETR4","tipoOperacao":"COMPRA","tipoAtivo":"ACAO","moeda":"BRL",
                                 "quantidade":1000,"precoUnitario":30.00,"taxas":0,"dataOperacao":"2026-08-01","observacao":"Compra teste"}
                                """))
                .andExpect(status().isOk());

        // Mes 09: venda de R$ 10.000 -> ISENTO
        mockMvc.perform(post("/api/carteira/operacoes").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ticker":"PETR4","tipoOperacao":"VENDA","tipoAtivo":"ACAO","moeda":"BRL",
                                 "quantidade":250,"precoUnitario":40.00,"taxas":10,"dataOperacao":"2026-09-10"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/carteira/imposto-renda").cookie(session).param("mes", "2026-09"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vendasMesAcoesBrl").value(10000.0))
                .andExpect(jsonPath("$.limiteIsencaoBrl").value(20000.0))
                .andExpect(jsonPath("$.statusIsencao").value("ISENTO"))
                .andExpect(jsonPath("$.resumoPorClasse.ACAO.lucroPrejuizoLiquidoBrl").value(2490.0))
                .andExpect(jsonPath("$.resumoPorClasse.ACAO.impostoEstimadoBrl").value(0.0))
                .andExpect(jsonPath("$.avisoLegal", containsString("ReVar")));

        // Mes 10: venda de R$ 17.500 -> ATENCAO_PROXIMO_LIMITE
        mockMvc.perform(post("/api/carteira/operacoes").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ticker":"PETR4","tipoOperacao":"VENDA","tipoAtivo":"ACAO","moeda":"BRL",
                                 "quantidade":500,"precoUnitario":35.00,"taxas":0,"dataOperacao":"2026-10-15"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/carteira/imposto-renda").cookie(session).param("mes", "2026-10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusIsencao").value("ATENCAO_PROXIMO_LIMITE"))
                .andExpect(jsonPath("$.vendasMesAcoesBrl").value(17500.0));

        // Mes 11: venda de R$ 22.000 -> TRIBUTAVEL (compra antes) + venda FII
        mockMvc.perform(post("/api/carteira/operacoes").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ticker":"ITUB4","tipoOperacao":"COMPRA","tipoAtivo":"ACAO","moeda":"BRL",
                                 "quantidade":1000,"precoUnitario":20.00,"taxas":0,"dataOperacao":"2026-11-01"}
                                """))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/carteira/operacoes").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ticker":"ITUB4","tipoOperacao":"VENDA","tipoAtivo":"ACAO","moeda":"BRL",
                                 "quantidade":1000,"precoUnitario":22.00,"taxas":0,"dataOperacao":"2026-11-20"}
                                """))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/carteira/operacoes").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ticker":"MXRF11","tipoOperacao":"COMPRA","tipoAtivo":"FII","moeda":"BRL",
                                 "quantidade":100,"precoUnitario":8.00,"taxas":0,"dataOperacao":"2026-11-02"}
                                """))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/carteira/operacoes").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"ticker":"MXRF11","tipoOperacao":"VENDA","tipoAtivo":"FII","moeda":"BRL",
                                 "quantidade":100,"precoUnitario":10.00,"taxas":0,"dataOperacao":"2026-11-22"}
                                """))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/carteira/imposto-renda").cookie(session).param("mes", "2026-11"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusIsencao").value("TRIBUTAVEL"))
                .andExpect(jsonPath("$.saldoRestanteIsencao").value(0.0))
                .andExpect(jsonPath("$.resumoPorClasse.ACAO.lucroPrejuizoLiquidoBrl").value(2000.0))
                .andExpect(jsonPath("$.resumoPorClasse.ACAO.impostoEstimadoBrl").value(300.0))
                .andExpect(jsonPath("$.resumoPorClasse.FII.lucroPrejuizoLiquidoBrl").value(200.0))
                .andExpect(jsonPath("$.resumoPorClasse.FII.impostoEstimadoBrl").value(40.0))
                .andExpect(jsonPath("$.impostoTotalEstimadoBrl").value(340.0));
    }

    @Test
    void pilar4_metasDeAlocacaoEMotorHibridoDeAporte() throws Exception {
        Cookie session = registerUser("pilar4@candinvest.com");

        // Rejeita soma diferente de 100%
        mockMvc.perform(put("/api/carteira/metas").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ACAO\":50,\"FII\":30}"))
                .andExpect(status().isBadRequest());

        // Aceita soma exata = 100%
        String metasJson = """
                {
                  "ACAO": 30,
                  "FII": 25,
                  "ETF": 10,
                  "BDR": 0,
                  "RENDA_FIXA": 10,
                  "TESOURO_SELIC": 5,
                  "FUNDO": 0,
                  "GLOBAL": 20
                }
                """;
        mockMvc.perform(put("/api/carteira/metas").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON).content(metasJson))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.personalizada").value(true))
                .andExpect(jsonPath("$.somaPercentuais").value(100.0))
                .andExpect(jsonPath("$.metas.length()").value(8));

        // Testa os 3 modos de alocacao
        mockMvc.perform(get("/api/aporte/sugestao").cookie(session)
                        .param("valor", "3000")
                        .param("modoAlocacao", "TESE_AUTO"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modoAlocacao").value("TESE_AUTO"))
                .andExpect(jsonPath("$.totalDistribuido").value(3000.0));

        mockMvc.perform(get("/api/aporte/sugestao").cookie(session)
                        .param("valor", "3000")
                        .param("modoAlocacao", "METAS_USUARIO")
                        .param("qtdOpcoes", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modoAlocacao").value("METAS_USUARIO"))
                .andExpect(jsonPath("$.totalDistribuido").value(3000.0));

        mockMvc.perform(get("/api/aporte/sugestao").cookie(session)
                        .param("valor", "3000")
                        .param("modoAlocacao", "HIBRIDO")
                        .param("qtdOpcoes", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.modoAlocacao").value("HIBRIDO"))
                .andExpect(jsonPath("$.totalDistribuido").value(3000.0))
                .andExpect(jsonPath("$.alocacaoPorClasse.FII", greaterThan(0.0)))
                .andExpect(jsonPath("$.alocacaoPorClasse.GLOBAL", greaterThan(0.0)));

        // Com apenasComprar=false no modo HIBRIDO, inclui tambem ACAO (BBAS3 AGUARDAR no seed offline)
        mockMvc.perform(get("/api/aporte/sugestao").cookie(session)
                        .param("valor", "3000")
                        .param("modoAlocacao", "HIBRIDO")
                        .param("apenasComprar", "false")
                        .param("qtdOpcoes", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.alocacaoPorClasse.ACAO", greaterThan(0.0)));

        // Ze IA conhece as metas configuradas
        mockMvc.perform(post("/api/portfolio/ai-chat").cookie(session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"question\":\"quais minhas metas de alocacao?\",\"sessionId\":\"sess-metas\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contextTicker").value("METAS"))
                .andExpect(jsonPath("$.answer", containsString("GLOBAL")));
    }

    @Test
    void pilar5_modoGlobalMultiMoedaETeseGlobalUsd() throws Exception {
        assertThat(GlobalAssetUniverse.all().size()).isGreaterThanOrEqualTo(40);

        Cookie session = loginDemo();
        mockMvc.perform(get("/api/oportunidades").cookie(session)
                        .param("tiposAtivo", "GLOBAL")
                        .param("limite", "60"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalFiltrado", greaterThanOrEqualTo(40)))
                .andExpect(jsonPath("$.items[0].moeda").value("USD"));

        // Consolidacao BRL vs USD na mesma carteira
        MvcResult brlRes = mockMvc.perform(get("/api/portfolio").cookie(session).param("moeda", "BRL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moeda").value("BRL"))
                .andReturn();
        MvcResult usdRes = mockMvc.perform(get("/api/portfolio").cookie(session).param("moeda", "USD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moeda").value("USD"))
                .andExpect(jsonPath("$.fxRateUsdBrl", greaterThan(1.0)))
                .andReturn();

        assertThat(brlRes.getResponse().getContentAsString()).contains("\"moeda\":\"BRL\"");
        assertThat(usdRes.getResponse().getContentAsString()).contains("\"moeda\":\"USD\"");

        // Regras proprias do ThesisEngine para ativos globais USD (sem Barsi 6%)
        ThesisConfig config = new ThesisConfig(
                new ThesisConfig.Macro(0.0739, 0.1375, 0.0482, 1000.0),
                new ThesisConfig.Pesos(30, 25, 25, 20),
                new ThesisConfig.Acoes(0.06, 0.15, 0.20, 0.12, 0.15, 2.0, 3.0, 3.5, 1.5, 0.40, 0.85, 3, 4.15),
                new ThesisConfig.Fiis(1.05, 1.02, 0.020, 0.025, 1_000_000.0, 0.15, 0.30),
                new ThesisConfig.Semaforo(70, 65, 50),
                new ThesisConfig.Carteira(0.15, 0.30)
        );
        ValuationRule valRule = new ValuationRule();
        ThesisEngine engine = new ThesisEngine(
                List.of(new SolvencyBlockerRule(), valRule, new QualityRule(), new DividendPredictabilityRule()),
                valRule,
                config
        );

        AssetFundamentals jnj = GlobalAssetUniverse.find("JNJ").orElseThrow().toFundamentals("Test");
        ThesisEvaluation jnjEval = engine.evaluate(jnj, new BigDecimal("152.00"));
        assertThat(jnjEval.tetoBarsi6()).isEqualByComparingTo("0.00");
        assertThat(jnjEval.tetoAjustadoCdi()).isNull();
        assertThat(jnjEval.motivoIndisponibilidade()).contains("Teto Barsi 6% nao aplicado");

        AssetFundamentals missingGlobal = new AssetFundamentals(
                "XYZ", "Unknown US Corp", AssetType.STOCK_US, "US Tech", false, false, true,
                100.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0,
                false, false, false, false, 0, 0.0, 1_000_000.0, 0.0, 0.0, 0.05,
                "", "", "Yahoo", "2026-12-30",
                Set.of(AssetFundamentals.LPA, AssetFundamentals.ROE, AssetFundamentals.DIV_LIQ_EBITDA),
                "USD"
        );
        ThesisEvaluation incEval = engine.evaluate(missingGlobal, new BigDecimal("100.00"));
        assertThat(incEval.verdict()).isEqualTo(Verdict.INCONCLUSIVO);

        // AAPL e NVDA nao podem gerar margem negativa absurda (-1212% / -957%) nem preco-teto Barsi/Graham
        AssetFundamentals aapl = GlobalAssetUniverse.find("AAPL").orElseThrow().toFundamentals("Test");
        ThesisEvaluation aaplEval = engine.evaluate(aapl, new BigDecimal("232.00"));
        assertThat(aaplEval.applicableCeiling()).isEqualByComparingTo("0.00");
        assertThat(aaplEval.safetyMarginPct()).isEqualByComparingTo("0.00");
        assertThat(aaplEval.motivoIndisponibilidade()).contains("preco-teto N/A");

        AssetFundamentals nvda = GlobalAssetUniverse.find("NVDA").orElseThrow().toFundamentals("Test");
        ThesisEvaluation nvdaEval = engine.evaluate(nvda, new BigDecimal("138.00"));
        assertThat(nvdaEval.applicableCeiling()).isEqualByComparingTo("0.00");
        assertThat(nvdaEval.safetyMarginPct()).isEqualByComparingTo("0.00");
        assertThat(nvdaEval.verdict()).isEqualTo(Verdict.CARO);
    }

    @Test
    void regressaoBugsCriticos_rotaAtivosECarteiraVazia() throws Exception {
        Cookie emptyUser = registerUser("vazia@candinvest.com");

        // 1. /api/ativos/{ticker} funciona para ativos B3 e Global mesmo fora da carteira
        mockMvc.perform(get("/api/ativos/BBAS3").cookie(emptyUser).param("periodo", "1A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("BBAS3"))
                .andExpect(jsonPath("$.inPortfolio").value(false))
                .andExpect(jsonPath("$.moeda").value("BRL"));

        mockMvc.perform(get("/api/ativos/AAPL").cookie(emptyUser).param("periodo", "1A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ticker").value("AAPL"))
                .andExpect(jsonPath("$.inPortfolio").value(false))
                .andExpect(jsonPath("$.moeda").value("USD"))
                .andExpect(jsonPath("$.evaluation.applicableCeiling").value(0.0))
                .andExpect(jsonPath("$.evaluation.safetyMarginPct").value(0.0));

        // 2. Todos os endpoints da carteira respondem 200 OK com zeros e listas vazias para carteira com 0 ativos
        mockMvc.perform(get("/api/carteira/resumo").cookie(emptyUser).param("moeda", "BRL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalCurrentValue").value(0.0))
                .andExpect(jsonPath("$.assets").isEmpty());

        mockMvc.perform(get("/api/carteira/evolucao").cookie(emptyUser).param("periodo", "1A").param("moeda", "BRL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.patrimonioAtual").value(0.0))
                .andExpect(jsonPath("$.serie").isEmpty());

        mockMvc.perform(get("/api/carteira/proventos-agenda").cookie(emptyUser).param("moeda", "BRL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalRecebido12m").value(0.0))
                .andExpect(jsonPath("$.proximosProventos").isEmpty())
                .andExpect(jsonPath("$.historicoRecebidos").isEmpty())
                .andExpect(jsonPath("$.porAtivo").isEmpty());

        mockMvc.perform(get("/api/carteira/metas").cookie(emptyUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.metas.length()").value(8));

        mockMvc.perform(get("/api/carteira/imposto-renda").cookie(emptyUser).param("mes", "2026-12"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.vendasMesAcoesBrl").value(0.0))
                .andExpect(jsonPath("$.impostoTotalEstimadoBrl").value(0.0));

        mockMvc.perform(get("/api/carteira/atividade").cookie(emptyUser))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0))
                .andExpect(jsonPath("$.operacoes").isEmpty());
    }

    @Test
    void separacaoGlobalEuaCatalogo300PlusEApiGlobalDedica() throws Exception {
        var allGlobal = GlobalAssetUniverse.all();
        long uniqueTickers = allGlobal.stream().map(GlobalAssetUniverse.GlobalSeed::ticker).distinct().count();
        long stocksCount = allGlobal.stream().filter(s -> s.assetType() == AssetType.STOCK_US).count();
        long etfsCount = allGlobal.stream().filter(s -> s.assetType() == AssetType.ETF_US).count();
        long reitsCount = allGlobal.stream().filter(s -> s.assetType() == AssetType.REIT_US).count();

        assertThat(allGlobal.size()).isGreaterThanOrEqualTo(300);
        assertThat(uniqueTickers).isEqualTo(allGlobal.size());
        assertThat(stocksCount).isGreaterThanOrEqualTo(200);
        assertThat(etfsCount).isGreaterThanOrEqualTo(45);
        assertThat(reitsCount).isGreaterThanOrEqualTo(35);

        Cookie session = loginDemo();

        // /api/oportunidades padrao (mercado=B3) NAO mistura ativos GLOBAL
        mockMvc.perform(get("/api/oportunidades").cookie(session)
                        .param("mercado", "B3")
                        .param("limite", "100"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totaisPorClasse.GLOBAL").doesNotExist())
                .andExpect(jsonPath("$.items[?(@.tipoAtivo=='GLOBAL')]").isEmpty());

        // /api/global/oportunidades traz 300+ ativos USD + contexto macro EUA
        mockMvc.perform(get("/api/global/oportunidades").cookie(session)
                        .param("tamanho", "20")
                        .param("pagina", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalGlobal").value(allGlobal.size()))
                .andExpect(jsonPath("$.fxRateUsdBrl", greaterThan(1.0)))
                .andExpect(jsonPath("$.usTreasury10y").value(4.20))
                .andExpect(jsonPath("$.totaisPorSubClasse.STOCK_US").value((int) stocksCount))
                .andExpect(jsonPath("$.totaisPorSubClasse.ETF_US").value((int) etfsCount))
                .andExpect(jsonPath("$.totaisPorSubClasse.REIT_US").value((int) reitsCount))
                .andExpect(jsonPath("$.items.length()").value(20))
                .andExpect(jsonPath("$.items[0].moeda").value("USD"))
                .andExpect(jsonPath("$.items[0].tetoBarsi6").value(nullValue()));

        // Filtros por subClasse, tag e ordenacao
        mockMvc.perform(get("/api/global/oportunidades").cookie(session)
                        .param("subClasse", "REIT_US")
                        .param("ordenar", "DY")
                        .param("tamanho", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalFiltrado").value((int) reitsCount))
                .andExpect(jsonPath("$.items[0].subClasse").value("REIT_US"));

        mockMvc.perform(get("/api/global/oportunidades").cookie(session)
                        .param("tag", "BIG_TECH")
                        .param("tamanho", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalFiltrado", greaterThan(15)));

        mockMvc.perform(get("/api/global/oportunidades").cookie(session)
                        .param("tag", "DIVIDENDOS_USD")
                        .param("tamanho", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalFiltrado", greaterThan(50)));

        // Detalhe de ativo global inclui subClasse, pl, fxRateUsdBrl e usTreasury10y
        mockMvc.perform(get("/api/ativos/AAPL").cookie(session).param("periodo", "1A"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.moeda").value("USD"))
                .andExpect(jsonPath("$.subClasse").value("STOCK_US"))
                .andExpect(jsonPath("$.pl", greaterThan(10.0)))
                .andExpect(jsonPath("$.fxRateUsdBrl", greaterThan(1.0)))
                .andExpect(jsonPath("$.usTreasury10y").value(4.20));
    }
}
