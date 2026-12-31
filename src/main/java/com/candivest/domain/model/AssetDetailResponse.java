package com.candivest.domain.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.List;

public record AssetDetailResponse(
        String ticker,
        String name,
        AssetType assetType,
        String sector,
        boolean inPortfolio,
        BigDecimal quantity,
        BigDecimal averagePrice,
        BigDecimal currentPrice,
        String quoteProvider,
        BigDecimal currentValue,
        BigDecimal yieldOnCostPct,
        BigDecimal dividendYield12mPct,
        BigDecimal roePct,
        BigDecimal netDebtToEbitda,
        BigDecimal dailyLiquidity,
        BigDecimal vacancyRatePct,
        BigDecimal payoutRatioPct,
        String catalysts,
        String risks,
        String fundamentalSource,
        ThesisEvaluation evaluation,
        QualitativeRedFlags qualitativeRedFlags,
        List<PricePoint> priceHistory,
        List<DividendPoint> dividendHistory,
        String fonteDados,
        BigDecimal cdiPct,
        BigDecimal tetoAjustadoCdi,
        String motivoIndisponibilidade,
        String moeda,
        String periodo,
        BigDecimal pl,
        BigDecimal fxRateUsdBrl,
        BigDecimal usTreasury10y
) {
    public AssetDetailResponse {
        moeda = (moeda == null || moeda.isBlank())
                ? (assetType != null && assetType.isGlobal() ? "USD" : "BRL")
                : moeda.trim().toUpperCase();
        periodo = (periodo == null || periodo.isBlank()) ? "1A" : periodo.trim().toUpperCase();
    }

    @JsonProperty("subClasse")
    public String subClasse() {
        return assetType != null ? assetType.name() : null;
    }
}
