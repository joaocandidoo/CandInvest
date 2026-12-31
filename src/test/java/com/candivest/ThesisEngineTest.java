package com.candivest;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.RuleStatus;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.Verdict;
import com.candivest.domain.rule.DividendPredictabilityRule;
import com.candivest.domain.rule.QualityRule;
import com.candivest.domain.rule.SolvencyBlockerRule;
import com.candivest.domain.rule.ValuationRule;
import com.candivest.domain.service.ThesisEngine;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ThesisEngineTest {

    private ThesisEngine engine;

    @BeforeEach
    void setUp() {
        ThesisConfig config = new ThesisConfig(
                new ThesisConfig.Macro(0.0739, 0.1375, 0.0482, 1000.0),
                new ThesisConfig.Pesos(30, 25, 25, 20),
                new ThesisConfig.Acoes(0.06, 0.15, 0.20, 0.12, 0.15, 2.0, 3.0, 3.5, 1.5, 0.40, 0.85, 3, 4.15),
                new ThesisConfig.Fiis(1.05, 1.02, 0.020, 0.025, 1_000_000.0, 0.15, 0.30),
                new ThesisConfig.Semaforo(70, 65, 50),
                new ThesisConfig.Carteira(0.15, 0.30)
        );
        ValuationRule valuation = new ValuationRule();
        engine = new ThesisEngine(
                List.of(new SolvencyBlockerRule(), valuation, new QualityRule(), new DividendPredictabilityRule()),
                valuation,
                config
        );
    }

    @Test
    void deveBloquearTaesaQuandoAlavancagemUltrapassaTetoDe35x() {
        AssetFundamentals taesa = new AssetFundamentals(
                "TAEE11", "Taesa", AssetType.ACAO, "Energia", false, false, true,
                39.02, 23.87, 4.78, 3.00, 0.0801, 0.2066, 0.2426,
                4.75, 3.70, 0.7465, false, false, false, false, 6, 4.60,
                65_000_000, 0, 0, 0.15, "", "", "Bigdata.com", "2026-12-22"
        );

        ThesisEvaluation eval = engine.evaluate(taesa, new BigDecimal("39.02"));

        assertThat(eval.blocked()).isTrue();
        assertThat(eval.verdict()).isEqualTo(Verdict.EVITAR);
        assertThat(eval.decisionMessage()).contains("4,75x");
    }

    @Test
    void deveAplicarExcecaoFinanceiraParaBancoDoBrasilEAguardarPorRoeBaixo() {
        AssetFundamentals bbas = new AssetFundamentals(
                "BBAS3", "Banco do Brasil", AssetType.ACAO, "Financeiro", true, false, true,
                14.93, 32.91, 1.93, 1.45, 0.0411, 0.0588, 0.1456,
                15.78, 0.19, 0.3536, false, false, false, false, 5, 1.0,
                380_000_000, 0, 0, 0.15, "", "", "Bigdata.com", "2026-12-22"
        );

        ThesisEvaluation eval = engine.evaluate(bbas, new BigDecimal("14.93"));

        assertThat(eval.blocked()).isFalse();
        assertThat(eval.verdict()).isEqualTo(Verdict.AGUARDAR);
        assertThat(eval.rules().get(0).status()).isEqualTo(RuleStatus.ALERTA);
    }

    @Test
    void deveClassificarWegComoCaroParaRendaPassiva() {
        AssetFundamentals weg = new AssetFundamentals(
                "WEGE3", "WEG", AssetType.ACAO, "Industria", false, false, true,
                47.64, 5.09, 1.49, 0.75, 0.0084, 0.3389, 0.3032,
                -0.18, 1.54, 0.6330, false, false, false, false, 8, 7.90,
                290_000_000, 0, 0, 0.15, "", "", "Bigdata.com", "2026-12-22"
        );

        ThesisEvaluation eval = engine.evaluate(weg, new BigDecimal("47.64"));

        assertThat(eval.blocked()).isFalse();
        assertThat(eval.verdict()).isEqualTo(Verdict.CARO);
        assertThat(eval.safetyMarginPct()).isNegative();
    }

    @Test
    void deveAprovarMxrf11EAguardarHglg11PeloSpreadSobreNtnb() {
        AssetFundamentals mxrf = new AssetFundamentals(
                "MXRF11", "Maxi Renda", AssetType.FII_PAPEL, "FII Papel", false, false, true,
                8.55, 9.29, 0, 1.19, 0.1386, 0, 0, 0, 0, 0.95,
                false, false, false, false, 0, 0,
                18_300_000, 0, 0.08, 0.17, "", "", "Bigdata.com", "2026-12-22"
        );
        AssetFundamentals hglg = new AssetFundamentals(
                "HGLG11", "Patria Log", AssetType.FII_TIJOLO, "FII Logistica", false, false, true,
                147.00, 166.91, 0, 13.55, 0.0933, 0, 0, 0, 0, 0.95,
                false, false, false, false, 0, 0,
                17_330_000, 0.025, 0.12, 0.20, "", "", "Bigdata.com", "2026-12-22"
        );

        ThesisEvaluation evalMxrf = engine.evaluate(mxrf, new BigDecimal("8.55"));
        ThesisEvaluation evalHglg = engine.evaluate(hglg, new BigDecimal("147.00"));

        assertThat(evalMxrf.verdict()).isEqualTo(Verdict.COMPRAR);
        assertThat(evalHglg.verdict()).isEqualTo(Verdict.AGUARDAR);
    }

    @Test
    void deveBloquearFiiComLiquidezAbaixoDeUmMilhaoFormatadoEmPtBr() {
        AssetFundamentals fiiBaixaLiq = new AssetFundamentals(
                "TEST11", "FII Teste Liquidez", AssetType.FII_TIJOLO, "FII Lajes", false, false, true,
                9.50, 100.00, 0, 1.20, 0.1263, 0, 0, 0, 0, 0.95,
                false, false, false, false, 0, 0,
                146_128.0, 0.05, 0.10, 0.15, "", "", "Bigdata.com", "2026-12-22"
        );

        ThesisEvaluation eval = engine.evaluate(fiiBaixaLiq, new BigDecimal("9.50"));

        assertThat(eval.blocked()).isTrue();
        assertThat(eval.verdict()).isEqualTo(Verdict.EVITAR);
        assertThat(eval.decisionMessage())
                .contains("liquidez diária de R$ 146.128,00 abaixo do mínimo de R$ 1 milhão");
    }
}
