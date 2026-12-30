package com.candivest.domain.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public record AssetFundamentals(
        String ticker,
        String name,
        AssetType assetType,
        String sector,
        boolean financialSector,
        boolean cyclical,
        boolean understandsBusiness,
        double referencePrice,
        double bookValuePerShare,
        double eps,
        double avgDividendPerShare,
        double dividendYield12m,
        double roe,
        double roe5yAvg,
        double netDebtToEbitda,
        double currentRatio,
        double payoutRatio,
        boolean payoutAbove100TwoYears,
        boolean lossInTwoOfLastThreeYears,
        boolean negativeOcfWithPositiveProfit,
        boolean recurringDilution,
        int piotroskiScore,
        double altmanZDoublePrime,
        double dailyLiquidity,
        double vacancyRate,
        double largestTenantShare,
        double targetWeight,
        String catalysts,
        String risks,
        String dataSource,
        String updatedAt,
        // Campos que a API nao devolveu (null de fato): LPA, VPA, ROE, PAYOUT, DIV_LIQ_EBITDA, DIVIDENDOS.
        Set<String> missingFields
) {
    public static final String LPA = "LPA";
    public static final String VPA = "VPA";
    public static final String ROE = "ROE";
    public static final String PAYOUT = "PAYOUT";
    public static final String DIV_LIQ_EBITDA = "DIV_LIQ_EBITDA";
    public static final String DIVIDENDOS = "DIVIDENDOS";
    private static final List<String> ORDER = List.of(LPA, VPA, ROE, PAYOUT, DIV_LIQ_EBITDA, DIVIDENDOS);

    public AssetFundamentals {
        missingFields = missingFields == null ? Set.of() : Set.copyOf(missingFields);
    }

    // Construtor legado (dados completos, sem campos ausentes).
    public AssetFundamentals(
            String ticker, String name, AssetType assetType, String sector, boolean financialSector,
            boolean cyclical, boolean understandsBusiness, double referencePrice, double bookValuePerShare,
            double eps, double avgDividendPerShare, double dividendYield12m, double roe, double roe5yAvg,
            double netDebtToEbitda, double currentRatio, double payoutRatio, boolean payoutAbove100TwoYears,
            boolean lossInTwoOfLastThreeYears, boolean negativeOcfWithPositiveProfit, boolean recurringDilution,
            int piotroskiScore, double altmanZDoublePrime, double dailyLiquidity, double vacancyRate,
            double largestTenantShare, double targetWeight, String catalysts, String risks, String dataSource,
            String updatedAt
    ) {
        this(ticker, name, assetType, sector, financialSector, cyclical, understandsBusiness, referencePrice,
                bookValuePerShare, eps, avgDividendPerShare, dividendYield12m, roe, roe5yAvg, netDebtToEbitda,
                currentRatio, payoutRatio, payoutAbove100TwoYears, lossInTwoOfLastThreeYears,
                negativeOcfWithPositiveProfit, recurringDilution, piotroskiScore, altmanZDoublePrime, dailyLiquidity,
                vacancyRate, largestTenantShare, targetWeight, catalysts, risks, dataSource, updatedAt, Set.of());
    }

    public boolean isMissing(String field) {
        return missingFields.contains(field);
    }

    // Campos ausentes que realmente se aplicam a esta classe (FII nao usa LPA/ROE/Payout; banco nao usa Div/EBITDA).
    public List<String> applicableMissing() {
        List<String> out = new ArrayList<>();
        for (String f : ORDER) {
            if (!missingFields.contains(f)) continue;
            if (assetType.isFii() && !(f.equals(VPA) || f.equals(DIVIDENDOS))) continue;
            if (financialSector && f.equals(DIV_LIQ_EBITDA)) continue;
            out.add(f);
        }
        return out;
    }
}
