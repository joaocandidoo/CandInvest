package com.candivest.domain.model;

// Probabilidades calibradas noul [0, 1] retornadas pelo gemini-decision-2 (Decisions API, 0 tokens de saida).
public record QualitativeRedFlags(
        String ticker,
        RedFlagItem creditOrTenantRisk,
        RedFlagItem regulatoryOrProvisionRisk,
        RedFlagItem dilutionOrNonRecurringDy,
        String sourceDocument,
        String model,
        String evaluatedAt
) {
    public record RedFlagItem(
            String label,
            double noulProbability,
            double confidence,
            boolean triggered
    ) {}
}
