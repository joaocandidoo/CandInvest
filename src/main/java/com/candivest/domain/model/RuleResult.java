package com.candivest.domain.model;

// Resultado de cada regra da tese: guarda o que foi checado, o status e o porquê em português direto.
public record RuleResult(
        String pillar,
        String concept,
        String measuredValue,
        RuleStatus status,
        int score,
        String explanation,
        String reference
) {
}
