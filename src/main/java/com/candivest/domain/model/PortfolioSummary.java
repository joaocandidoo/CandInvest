package com.candivest.domain.model;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

public record PortfolioSummary(
        BigDecimal totalInvested,
        BigDecimal totalCurrentValue,
        BigDecimal totalProfitLoss,
        BigDecimal totalProfitLossPct,
        BigDecimal estimatedAnnualIncome,
        BigDecimal estimatedMonthlyIncome,
        BigDecimal portfolioDividendYieldPct,
        BigDecimal realReturnVsIpcaPct,
        BigDecimal hhiConcentration,
        BigDecimal effectiveAssetCount,
        BigDecimal plannedContribution,
        double ntnbRealRatePct,
        double selicNominalPct,
        double ipcaAnnualPct,
        Map<String, BigDecimal> allocationByClassPct,
        List<String> concentrationAlerts,
        List<AssetReport> assets,
        String moeda,
        BigDecimal fxRateUsdBrl
) {
    public PortfolioSummary {
        moeda = (moeda == null || moeda.isBlank()) ? "BRL" : moeda.trim().toUpperCase();
    }

    public PortfolioSummary(
            BigDecimal totalInvested, BigDecimal totalCurrentValue, BigDecimal totalProfitLoss,
            BigDecimal totalProfitLossPct, BigDecimal estimatedAnnualIncome, BigDecimal estimatedMonthlyIncome,
            BigDecimal portfolioDividendYieldPct, BigDecimal realReturnVsIpcaPct, BigDecimal hhiConcentration,
            BigDecimal effectiveAssetCount, BigDecimal plannedContribution, double ntnbRealRatePct,
            double selicNominalPct, double ipcaAnnualPct, Map<String, BigDecimal> allocationByClassPct,
            List<String> concentrationAlerts, List<AssetReport> assets
    ) {
        this(totalInvested, totalCurrentValue, totalProfitLoss, totalProfitLossPct, estimatedAnnualIncome,
                estimatedMonthlyIncome, portfolioDividendYieldPct, realReturnVsIpcaPct, hhiConcentration,
                effectiveAssetCount, plannedContribution, ntnbRealRatePct, selicNominalPct, ipcaAnnualPct,
                allocationByClassPct, concentrationAlerts, assets, "BRL", new BigDecimal("5.50"));
    }
}
