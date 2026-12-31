package com.candivest.domain.rule;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.RuleResult;
import com.candivest.domain.model.RuleStatus;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Component
public class SolvencyBlockerRule implements ThesisRule {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");

    @Override
    public RuleResult evaluate(AssetFundamentals asset, BigDecimal currentPrice, ThesisConfig config) {
        List<String> blockers = new ArrayList<>();

        if (!asset.understandsBusiness()) {
            blockers.add("negocio fora do circulo de competencia");
        }
        if (asset.lossInTwoOfLastThreeYears()) {
            blockers.add("prejuizo liquido em 2 dos ultimos 3 anos");
        }
        if (asset.payoutAbove100TwoYears()) {
            blockers.add("payout acima de 100% por 2 anos seguidos");
        }
        if (asset.negativeOcfWithPositiveProfit()) {
            blockers.add("fluxo de caixa operacional negativo com lucro contabil positivo");
        }
        if (asset.recurringDilution()) {
            blockers.add("emissao recorrente de acoes diluindo o acionista");
        }

        if (asset.assetType().isGlobal()) {
            return evaluateGlobalSafety(asset, config, blockers);
        }
        if (asset.assetType().isFii()) {
            return evaluateFiiSafety(asset, config, blockers);
        }
        if (asset.financialSector()) {
            return evaluateFinancialSector(asset, blockers);
        }
        return evaluateRegularStock(asset, config, blockers);
    }

    private RuleResult evaluateGlobalSafety(AssetFundamentals asset, ThesisConfig config, List<String> blockers) {
        if (asset.assetType() == AssetType.ETF_US) {
            return new RuleResult("Seguranca", "Seguranca Global (ETF USD)",
                    String.format(PT_BR, "Liq. US$ %.1f mi/dia", asset.dailyLiquidity() / 1_000_000.0),
                    RuleStatus.APROVADO, asset.dailyLiquidity() >= 10_000_000.0 ? 85 : 68,
                    "ETF global liquido em dolar.", "Tese Global USD");
        }
        if (asset.assetType() == AssetType.REIT_US) {
            if (!asset.financialSector() && asset.netDebtToEbitda() > 8.0) {
                blockers.add(String.format(PT_BR, "Div. Liq./EBITDA em %.2fx acima do teto de REITs (8,0x)", asset.netDebtToEbitda()));
            }
            if (!blockers.isEmpty()) {
                return new RuleResult("Seguranca", "Seguranca REIT Global (USD)",
                        String.format(PT_BR, "Div/EBITDA %.2fx", asset.netDebtToEbitda()),
                        RuleStatus.BLOQUEADO, 0, "Bloqueio acionado: " + String.join("; ", blockers) + ".", "Tese Global USD");
            }
            return new RuleResult("Seguranca", "Seguranca REIT Global (USD)",
                    String.format(PT_BR, "Div/EBITDA %.2fx | Liq. US$ %.0f mi", asset.netDebtToEbitda(), asset.dailyLiquidity() / 1_000_000.0),
                    RuleStatus.APROVADO, 82,
                    "Alavancagem sob controle para padrao de REITs americanos.", "Tese Global USD");
        }
        if (asset.financialSector()) {
            return evaluateFinancialSector(asset, blockers);
        }
        if (asset.isMissing(AssetFundamentals.DIV_LIQ_EBITDA) && blockers.isEmpty()) {
            return Inconclusive.of("Seguranca", "Seguranca Global (Munger USD)", "Div. Liq./EBITDA", "Tese Global USD");
        }
        if (asset.netDebtToEbitda() > config.acoes().dividaEbitdaBloqueio()) {
            blockers.add(String.format(PT_BR, "Div. Liq./EBITDA em %.2fx acima do bloqueio de %.1fx",
                    asset.netDebtToEbitda(), config.acoes().dividaEbitdaBloqueio()));
        }
        if (!blockers.isEmpty()) {
            return new RuleResult("Seguranca", "Seguranca Global (Munger USD)",
                    String.format(PT_BR, "Div/EBITDA %.2fx", asset.netDebtToEbitda()),
                    RuleStatus.BLOQUEADO, 0, "Compra bloqueada: " + String.join("; ", blockers) + ".", "Tese Global USD");
        }
        int score = asset.netDebtToEbitda() <= 1.5 ? 88 : (asset.netDebtToEbitda() <= 2.5 ? 78 : 68);
        return new RuleResult("Seguranca", "Seguranca Global (Munger USD)",
                String.format(PT_BR, "Div/EBITDA %.2fx", asset.netDebtToEbitda()),
                RuleStatus.APROVADO, score,
                asset.netDebtToEbitda() < 0 ? "Opera com caixa liquido em USD." : "Alavancagem controlada em USD.",
                "Tese Global USD");
    }

    private RuleResult evaluateFiiSafety(AssetFundamentals asset, ThesisConfig config, List<String> blockers) {
        if (asset.dailyLiquidity() < config.fiis().liquidezDiariaMinima()) {
            blockers.add(String.format(PT_BR, "liquidez diária de %s abaixo do mínimo de %s",
                    formatBrl(asset.dailyLiquidity()), formatMinLiquidity(config.fiis().liquidezDiariaMinima())));
        }
        if (asset.assetType() == AssetType.FII_TIJOLO && asset.vacancyRate() > config.fiis().vacanciaMaxima()) {
            blockers.add(String.format(PT_BR, "vacancia de %.1f%% acima do teto de %.0f%%",
                    asset.vacancyRate() * 100, config.fiis().vacanciaMaxima() * 100));
        }
        if (asset.largestTenantShare() > config.fiis().maiorInquilinoMax()) {
            blockers.add(String.format(PT_BR, "concentracao de %.1f%% em um unico devedor/inquilino",
                    asset.largestTenantShare() * 100));
        }

        String metric = String.format(PT_BR, "Liq. R$ %.1f mi/dia | Conc. %.1f%%",
                asset.dailyLiquidity() / 1_000_000.0, asset.largestTenantShare() * 100);

        if (!blockers.isEmpty()) {
            return new RuleResult(
                    "Seguranca", "Bloqueios de Risco (Munger / FII)", metric,
                    RuleStatus.BLOQUEADO, 0,
                    "Bloqueio acionado: " + String.join("; ", blockers) + ".",
                    "Tese Candivest (Secoes 3 e 5)"
            );
        }

        return new RuleResult(
                "Seguranca", "Bloqueios de Risco (Munger / FII)", metric,
                RuleStatus.APROVADO, 92,
                "Sem travas de risco: liquidez folgada acima de " + formatMinLiquidity(config.fiis().liquidezDiariaMinima()) + "/dia e carteira sem concentracao excessiva.",
                "Tese Candivest (Secoes 3 e 5)"
        );
    }

    private RuleResult evaluateFinancialSector(AssetFundamentals asset, List<String> blockers) {
        if (!blockers.isEmpty()) {
            return new RuleResult(
                    "Seguranca", "Inversao de Munger (Setor Financeiro)", "Bloqueios: " + blockers.size(),
                    RuleStatus.BLOQUEADO, 0,
                    "Bloqueio acionado: " + String.join("; ", blockers) + ".",
                    "Tese Candivest (Secao 3)"
            );
        }
        // Bancos operam alavancados por natureza; a tese pula Div/EBITDA, Altman Z'' e liquidez corrente.
        boolean lowRoeAlert = asset.roe() < 0.10;
        RuleStatus status = lowRoeAlert ? RuleStatus.ALERTA : RuleStatus.ISENTO;
        int score = lowRoeAlert ? 65 : 85;
        String explanation = lowRoeAlert
                ? String.format(PT_BR,
                "Banco isento de Div./EBITDA e Altman Z'', sem bloqueios fatais, mas o ROE caiu para %.1f%% por provisoes de credito.",
                asset.roe() * 100)
                : "Banco isento de Div./EBITDA e Altman Z'', sem prejuizos recentes nem travas de risco.";

        return new RuleResult(
                "Seguranca", "Inversao de Munger (Excecao Bancos)",
                String.format(PT_BR, "ROE %.1f%% (isento Div/EBITDA)", asset.roe() * 100),
                status, score, explanation, "Tese Candivest (Secao 3 - Excecao Financeiro)"
        );
    }

    private RuleResult evaluateRegularStock(AssetFundamentals asset, ThesisConfig config, List<String> blockers) {
        var rules = config.acoes();
        if (asset.netDebtToEbitda() > rules.dividaEbitdaBloqueio()) {
            blockers.add(String.format(PT_BR, "Div. Liq./EBITDA em %.2fx acima do bloqueio de %.1fx",
                    asset.netDebtToEbitda(), rules.dividaEbitdaBloqueio()));
        }
        if (asset.piotroskiScore() > 0 && asset.piotroskiScore() <= rules.piotroskiBloqueio()) {
            blockers.add("Piotroski F-Score em " + asset.piotroskiScore() + " (limite <= " + rules.piotroskiBloqueio() + ")");
        }
        if (asset.altmanZDoublePrime() > 0 && asset.altmanZDoublePrime() < rules.altmanZBloqueio()) {
            blockers.add(String.format(PT_BR, "Altman Z'' em %.2f abaixo do piso de %.2f",
                    asset.altmanZDoublePrime(), rules.altmanZBloqueio()));
        }

        if (blockers.isEmpty() && asset.isMissing(AssetFundamentals.DIV_LIQ_EBITDA)) {
            return Inconclusive.of("Seguranca", "Bloqueios Automaticos (Munger)",
                    "Div. Liq./EBITDA (EBITDA negativo ou indisponivel)",
                    "Tese Candivest (Secoes 3 e 4)");
        }
        String metric = asset.isMissing(AssetFundamentals.DIV_LIQ_EBITDA)
                ? "Div/EBITDA n/d"
                : String.format(PT_BR, "Div/EBITDA %.2fx | Liq.Corr %.2f", asset.netDebtToEbitda(), asset.currentRatio());

        if (!blockers.isEmpty()) {
            return new RuleResult(
                    "Seguranca", "Bloqueios Automaticos (Munger)", metric,
                    RuleStatus.BLOQUEADO, 0,
                    "Compra bloqueada pela regra de seguranca: " + String.join("; ", blockers) + ".",
                    "Tese Candivest (Inversao de Munger / Secao 3)"
            );
        }

        int score = 70;
        if (asset.netDebtToEbitda() <= rules.dividaEbitdaIdeal()) {
            score += 20;
        } else if (asset.netDebtToEbitda() <= rules.dividaEbitdaAceitavel()) {
            score += 10;
        }
        if (asset.currentRatio() >= rules.liquidezCorrenteMinima()) {
            score += 10;
        }

        String debtNote = asset.netDebtToEbitda() < 0
                ? "Opera com caixa liquido e folga financeira."
                : String.format(PT_BR, "Divida controlada em %.2fx EBITDA.", asset.netDebtToEbitda());

        return new RuleResult(
                "Seguranca", "Bloqueios Automaticos (Munger)", metric,
                RuleStatus.APROVADO, Math.min(100, score),
                "Sem sinais de quebra. " + debtNote,
                "Tese Candivest (Secoes 3 e 4)"
        );
    }

    @Override
    public int weight(ThesisConfig config) {
        return config.pesos().seguranca();
    }

    private static String formatBrl(double value) {
        return String.format(PT_BR, "R$ %,.2f", value);
    }

    private static String formatMinLiquidity(double minLiquidity) {
        if (Math.abs(minLiquidity - 1_000_000.0) < 0.01) {
            return "R$ 1 milhão";
        }
        return formatBrl(minLiquidity);
    }
}
