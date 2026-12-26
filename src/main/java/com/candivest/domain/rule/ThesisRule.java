package com.candivest.domain.rule;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.RuleResult;

import java.math.BigDecimal;

// Cada pilar da tese implementa este contrato de forma isolada (Strategy Pattern).
public interface ThesisRule {

    RuleResult evaluate(AssetFundamentals asset, BigDecimal currentPrice, ThesisConfig config);

    int weight(ThesisConfig config);
}
