package com.candivest.domain.model;

import java.util.Set;

// Classe de ativo para catalogo, oportunidades e filtros de aporte.
public enum TipoAtivo {
    ACAO, FII, ETF, BDR, TESOURO_SELIC, RENDA_FIXA, FUNDO, GLOBAL;

    public static final Set<String> KNOWN_ETFS = Set.of(
            "BOVA11", "IVVB11", "SMAL11", "BOVV11", "BOVB11", "HASH11", "GOLD11", "DIVO11",
            "NDIV11", "NSDV11", "NASD11", "SPXI11", "WRLD11", "XINA11", "EURP11", "ACWI11",
            "IMAB11", "IRFM11", "B5P211", "IB5M11", "FIXA11", "LFTS11", "LFTB11", "DEBB11",
            "MATB11", "FIND11", "ECOO11", "PIBB11", "BBSD11", "QBTC11", "QETH11", "ETHE11",
            "BITH11", "TECK11", "USTK11", "SVAL11", "TRIG11", "CHIP11", "UTEC11", "BRAX11",
            "DIVD11", "BBOI11", "CORN11", "ALUG11", "REVE11", "GOVE11", "ISUS11", "GENB11"
    );

    public static TipoAtivo classify(String ticker, AssetType type) {
        if (type != null && type.isGlobal()) return GLOBAL;
        String t = ticker == null ? "" : ticker.trim().toUpperCase();
        if (t.startsWith("TESOURO")) return TESOURO_SELIC;
        if (t.startsWith("CDB-") || t.startsWith("LCI-") || t.startsWith("LCA-") || t.startsWith("CRI-")) return RENDA_FIXA;
        if (t.startsWith("FUNDO-")) return FUNDO;
        if (KNOWN_ETFS.contains(t)) return ETF;
        if (t.matches("^[A-Z]{4}(3[2-5]|39)$")) return BDR;
        if (type != null && type.isFii()) return FII;
        if (t.matches("^[A-Z]{1,5}(-[A-Z]{1,2})?$") && !t.matches("^[A-Z]{4}\\d{1,2}B?$")) return GLOBAL;
        return ACAO;
    }

    public boolean isFixedIncomeOrFund() {
        return this == TESOURO_SELIC || this == RENDA_FIXA || this == FUNDO;
    }
}
