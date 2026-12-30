package com.candivest.domain.model;

public enum AssetType {
    ACAO,
    FII_TIJOLO,
    FII_PAPEL,
    STOCK_US,
    ETF_US,
    REIT_US;

    public boolean isFii() {
        return this == FII_TIJOLO || this == FII_PAPEL;
    }

    public boolean isGlobal() {
        return this == STOCK_US || this == ETF_US || this == REIT_US;
    }
}
