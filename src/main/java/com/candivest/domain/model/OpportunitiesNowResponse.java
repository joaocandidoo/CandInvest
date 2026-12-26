package com.candivest.domain.model;

import java.math.BigDecimal;
import java.util.List;

public record OpportunitiesNowResponse(
        String checkedAtIso,
        String checkedAtDisplay,
        int scannedCount,
        int approvedCount,
        List<OpportunityItem> items
) {
    public record OpportunityItem(
            String ticker,
            String name,
            AssetType assetType,
            String sector,
            BigDecimal livePrice,
            String quoteProvider,
            String quoteTimeDisplay,
            BigDecimal applicableCeiling,
            BigDecimal safetyMarginPct,
            BigDecimal pvpRatio,
            BigDecimal spreadOverNtnbPp,
            int candivestScore,
            String shortSummary
    ) {}
}
