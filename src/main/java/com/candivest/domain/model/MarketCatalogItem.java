package com.candivest.domain.model;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;

public record MarketCatalogItem(
        String ticker,
        String name,
        TipoAtivo tipoAtivo,
        AssetType assetType,
        String sector,
        boolean inPortfolio,
        BigDecimal price,
        BigDecimal pl,
        BigDecimal pvp,
        BigDecimal dyPct,
        BigDecimal roePct,
        BigDecimal divLiqEbitda,
        BigDecimal liquidezDiaria,
        BigDecimal rentabilidadeAnualPct,
        BigDecimal tetoAplicavel,
        BigDecimal tetoBarsi6,
        BigDecimal tetoAjustadoCdi,
        BigDecimal cdiPct,
        BigDecimal margemSegurancaPct,
        BigDecimal spreadNtnbPp,
        Verdict verdict,
        int score,
        String shortSummary,
        String motivoIndisponibilidade,
        List<String> camposFaltantes,
        String fonteDados,
        String updatedAt,
        String moeda,
        List<String> tags
) {
    public MarketCatalogItem {
        camposFaltantes = camposFaltantes == null ? List.of() : List.copyOf(camposFaltantes);
        moeda = (moeda == null || moeda.isBlank())
                ? ((assetType != null && assetType.isGlobal()) || tipoAtivo == TipoAtivo.GLOBAL ? "USD" : "BRL")
                : moeda.trim().toUpperCase(Locale.ROOT);
        tags = tags == null ? List.of() : List.copyOf(tags);
    }

    public MarketCatalogItem(
            String ticker, String name, TipoAtivo tipoAtivo, AssetType assetType, String sector,
            boolean inPortfolio, BigDecimal price, BigDecimal pl, BigDecimal pvp, BigDecimal dyPct,
            BigDecimal roePct, BigDecimal divLiqEbitda, BigDecimal liquidezDiaria,
            BigDecimal rentabilidadeAnualPct, BigDecimal tetoAplicavel, BigDecimal tetoBarsi6,
            BigDecimal tetoAjustadoCdi, BigDecimal cdiPct, BigDecimal margemSegurancaPct,
            BigDecimal spreadNtnbPp, Verdict verdict, int score, String shortSummary,
            String motivoIndisponibilidade, List<String> camposFaltantes, String fonteDados, String updatedAt,
            String moeda
    ) {
        this(ticker, name, tipoAtivo, assetType, sector, inPortfolio, price, pl, pvp, dyPct, roePct,
                divLiqEbitda, liquidezDiaria, rentabilidadeAnualPct, tetoAplicavel, tetoBarsi6,
                tetoAjustadoCdi, cdiPct, margemSegurancaPct, spreadNtnbPp, verdict, score, shortSummary,
                motivoIndisponibilidade, camposFaltantes, fonteDados, updatedAt, moeda, List.of());
    }

    public MarketCatalogItem(
            String ticker, String name, TipoAtivo tipoAtivo, AssetType assetType, String sector,
            boolean inPortfolio, BigDecimal price, BigDecimal pl, BigDecimal pvp, BigDecimal dyPct,
            BigDecimal roePct, BigDecimal divLiqEbitda, BigDecimal liquidezDiaria,
            BigDecimal rentabilidadeAnualPct, BigDecimal tetoAplicavel, BigDecimal tetoBarsi6,
            BigDecimal tetoAjustadoCdi, BigDecimal cdiPct, BigDecimal margemSegurancaPct,
            BigDecimal spreadNtnbPp, Verdict verdict, int score, String shortSummary,
            String motivoIndisponibilidade, List<String> camposFaltantes, String fonteDados, String updatedAt
    ) {
        this(ticker, name, tipoAtivo, assetType, sector, inPortfolio, price, pl, pvp, dyPct, roePct,
                divLiqEbitda, liquidezDiaria, rentabilidadeAnualPct, tetoAplicavel, tetoBarsi6,
                tetoAjustadoCdi, cdiPct, margemSegurancaPct, spreadNtnbPp, verdict, score, shortSummary,
                motivoIndisponibilidade, camposFaltantes, fonteDados, updatedAt,
                (assetType != null && assetType.isGlobal()) || tipoAtivo == TipoAtivo.GLOBAL ? "USD" : "BRL",
                List.of());
    }

    @JsonProperty("subClasse")
    public String subClasse() {
        return assetType != null ? assetType.name() : null;
    }

    public MarketCatalogItem withInPortfolio(boolean owned) {
        if (this.inPortfolio == owned) {
            return this;
        }
        return new MarketCatalogItem(
                ticker, name, tipoAtivo, assetType, sector, owned,
                price, pl, pvp, dyPct, roePct, divLiqEbitda, liquidezDiaria,
                rentabilidadeAnualPct, tetoAplicavel, tetoBarsi6, tetoAjustadoCdi, cdiPct,
                margemSegurancaPct, spreadNtnbPp, verdict, score, shortSummary,
                motivoIndisponibilidade, camposFaltantes, fonteDados, updatedAt, moeda, tags
        );
    }
}
