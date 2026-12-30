package com.candivest.application;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.PortfolioSummary;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

// Garante que nenhum CPF, CNPJ, conta bancaria, e-mail ou saldo pessoal sensivel seja enviado para APIs externas.
@Component
public class PrivacySanitizer {

    private static final Pattern CPF_FMT = Pattern.compile("\\b\\d{3}\\.\\d{3}\\.\\d{3}-\\d{2}\\b");
    private static final Pattern CPF_RAW = Pattern.compile("\\b\\d{11}\\b");
    private static final Pattern CNPJ_FMT = Pattern.compile("\\b\\d{2}\\.\\d{3}\\.\\d{3}/\\d{4}-\\d{2}\\b");
    private static final Pattern EMAIL = Pattern.compile("[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}");
    private static final Pattern BANK_ACCT = Pattern.compile("(?i)(ag[eê]ncia|conta|cc|pix)\\s*[:#]?\\s*[0-9.-]{4,}");

    public String sanitizeText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String clean = CPF_FMT.matcher(raw).replaceAll("[CPF_REMOVIDO]");
        clean = CNPJ_FMT.matcher(clean).replaceAll("[CNPJ_REMOVIDO]");
        clean = EMAIL.matcher(clean).replaceAll("[EMAIL_REMOVIDO]");
        clean = BANK_ACCT.matcher(clean).replaceAll("[DADO_BANCARIO_REMOVIDO]");
        clean = CPF_RAW.matcher(clean).replaceAll("[DOC_REMOVIDO]");
        return clean.trim();
    }

    // Exporta apenas tickers publicos, multiplos de mercado, vereditos e pesos percentuais (sem quantidades/saldos pessoais).
    public Map<String, Object> toPublicPortfolioContext(PortfolioSummary summary, ThesisConfig config) {
        List<Map<String, Object>> publicAssets = summary.assets().stream().map(a -> {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("ticker", a.ticker());
            item.put("assetType", a.assetType().name());
            item.put("sector", a.sector());
            item.put("marketPrice", a.currentPrice());
            item.put("weightPct", a.currentWeightPct());
            item.put("targetWeightPct", a.targetWeightPct());
            item.put("verdict", a.evaluation().verdict().name());
            item.put("candivestScore", a.evaluation().candivestScore());
            item.put("applicableCeiling", a.evaluation().applicableCeiling());
            item.put("safetyMarginPct", a.evaluation().safetyMarginPct());
            item.put("pvpRatio", a.evaluation().pvpRatio());
            item.put("spreadOverNtnbPp", a.evaluation().spreadOverNtnbPp());
            item.put("shortSummary", a.evaluation().shortSummary());
            return item;
        }).toList();

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("macro", Map.of(
                "ntnbRealPct", summary.ntnbRealRatePct(),
                "bazinFloorPct", config.acoes().bazinPisoDy() * 100.0,
                "selicNominalPct", summary.selicNominalPct(),
                "ipcaAnnualPct", summary.ipcaAnnualPct()
        ));
        payload.put("diversification", Map.of(
                "hhi", summary.hhiConcentration(),
                "effectiveAssetCount", summary.effectiveAssetCount(),
                "allocationByClassPct", summary.allocationByClassPct(),
                "concentrationAlerts", summary.concentrationAlerts()
        ));
        payload.put("portfolioDividendYieldPct", summary.portfolioDividendYieldPct());
        payload.put("currency", summary.moeda());
        payload.put("fxRateUsdBrl", summary.fxRateUsdBrl());
        payload.put("assets", publicAssets);
        return payload;
    }

    public Map<String, Object> toPublicPortfolioContext(
            PortfolioSummary summary,
            ThesisConfig config,
            AllocationTargetService.AllocationTargetsResponse allocationTargets
    ) {
        Map<String, Object> payload = toPublicPortfolioContext(summary, config);
        if (allocationTargets != null) {
            payload.put("allocationTargets", Map.of(
                    "personalizada", allocationTargets.personalizada(),
                    "metas", allocationTargets.metas()
            ));
        }
        return payload;
    }
}
