package com.candivest.domain.model;

// Record imutavel mapeado pelo Structured Output (JSON Schema estrito) do gemini-helium sobre PDFs.
public record ExtractedFundamentals(
        String ticker,
        String name,
        String assetClass,
        String sector,
        double currentPrice,
        double bookValuePerShare,
        double pvp,
        double dividendYield12m,
        double dailyLiquidity,
        double vacancyRate,
        double largestTenantShare,
        double netDebtToEbitda,
        double roe,
        double payoutRatio,
        String summary
) {
}
