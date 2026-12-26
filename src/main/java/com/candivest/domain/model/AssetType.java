package com.candivest.domain.model;

public enum AssetType {
    ACAO,
    FII_TIJOLO,
    FII_PAPEL;

    public boolean isFii() {
        return this == FII_TIJOLO || this == FII_PAPEL;
    }
}
