package com.candivest.domain.rule;

import com.candivest.domain.model.RuleResult;
import com.candivest.domain.model.RuleStatus;

// Regra sem dado de entrada: 0 pontos, status INCONCLUSIVO (nunca valor padrao inventado).
final class Inconclusive {
    private Inconclusive() {}

    static RuleResult of(String pillar, String concept, String missing, String reference) {
        return new RuleResult(pillar, concept, "Sem dado: " + missing, RuleStatus.INCONCLUSIVO, 0,
                "Dado nao informado pela fonte (" + missing + "). Regra inconclusiva, nao pontua e bloqueia o selo COMPRAR.",
                reference);
    }
}
