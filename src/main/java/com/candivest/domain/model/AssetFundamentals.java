package com.candivest.domain.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
        Set<String> missingFields,
        String moeda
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
        moeda = (moeda == null || moeda.isBlank())
                ? (assetType != null && assetType.isGlobal() ? "USD" : "BRL")
                : moeda.trim().toUpperCase(Locale.ROOT);
    }

    // Construtor de 32 argumentos (compatibilidade com codigo/testes existentes).
    public AssetFundamentals(
            String ticker, String name, AssetType assetType, String sector, boolean financialSector,
            boolean cyclical, boolean understandsBusiness, double referencePrice, double bookValuePerShare,
            double eps, double avgDividendPerShare, double dividendYield12m, double roe, double roe5yAvg,
            double netDebtToEbitda, double currentRatio, double payoutRatio, boolean payoutAbove100TwoYears,
            boolean lossInTwoOfLastThreeYears, boolean negativeOcfWithPositiveProfit, boolean recurringDilution,
            int piotroskiScore, double altmanZDoublePrime, double dailyLiquidity, double vacancyRate,
            double largestTenantShare, double targetWeight, String catalysts, String risks, String dataSource,
            String updatedAt, Set<String> missingFields
    ) {
        this(ticker, name, assetType, sector, financialSector, cyclical, understandsBusiness, referencePrice,
                bookValuePerShare, eps, avgDividendPerShare, dividendYield12m, roe, roe5yAvg, netDebtToEbitda,
                currentRatio, payoutRatio, payoutAbove100TwoYears, lossInTwoOfLastThreeYears,
                negativeOcfWithPositiveProfit, recurringDilution, piotroskiScore, altmanZDoublePrime, dailyLiquidity,
                vacancyRate, largestTenantShare, targetWeight, catalysts, risks, dataSource, updatedAt, missingFields,
                assetType != null && assetType.isGlobal() ? "USD" : "BRL");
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
                vacancyRate, largestTenantShare, targetWeight, catalysts, risks, dataSource, updatedAt, Set.of(),
                assetType != null && assetType.isGlobal() ? "USD" : "BRL");
    }

    public boolean isMissing(String field) {
        return missingFields.contains(field);
    }

    // Campos ausentes que realmente se aplicam a esta classe.
    public List<String> applicableMissing() {
        if (assetType == AssetType.ETF_US) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String f : ORDER) {
            if (!missingFields.contains(f)) continue;
            if ((assetType.isFii() || assetType == AssetType.REIT_US) && !(f.equals(VPA) || f.equals(DIVIDENDOS))) continue;
            if (assetType == AssetType.STOCK_US && (f.equals(DIVIDENDOS) || f.equals(PAYOUT) || f.equals(VPA))) continue;
            if (financialSector && f.equals(DIV_LIQ_EBITDA)) continue;
            out.add(f);
        }
        return out;
    }
}
