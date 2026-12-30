package com.candivest.infrastructure.market;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.DividendPoint;
import com.candivest.domain.model.PricePoint;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

// Contrato unico para cotacao (com cache ou em tempo real), graficos de 12m e descoberta de qualquer ticker da B3.
public interface MarketDataProvider {

    record Quote(BigDecimal price, String provider, String fetchedAtIso) {}

    record AssetHistory(
            List<PricePoint> prices,
            List<DividendPoint> dividends,
            BigDecimal latestPrice,
            BigDecimal dailyLiquidity,
            String displayName
    ) {}

    record MacroRates(double selicPct, double cdiPct, double ipcaPct) {}

    record FundamentusStockRow(
            String ticker,
            double price,
            Double pl,
            Double pvp,
            Double dy,
            Double pEbit,
            Double evEbit,
            Double evEbitda,
            Double currentRatio,
            Double roe,
            double liquidity2m,
            Double divBrutPatrim
    ) {}

    record FundamentusFiiRow(
            String ticker,
            String segment,
            double price,
            Double ffoYield,
            Double dy,
            Double pvp,
            double liquidity,
            Double vacancy
    ) {}

    record BrapiListRow(
            String ticker,
            String name,
            double close,
            double volume,
            String sector,
            String type
    ) {}

    Quote getQuote(String ticker, double fallbackReferencePrice);

    Quote getFreshQuoteNow(String ticker, double fallbackReferencePrice);

    AssetHistory getHistory(String ticker, double fallbackPrice, double fallbackAnnualDividend);

    default AssetHistory getHistory(String ticker, String periodo, double fallbackPrice, double fallbackAnnualDividend) {
        return getHistory(ticker, fallbackPrice, fallbackAnnualDividend);
    }

    Optional<AssetFundamentals> fetchLiveFundamentals(String ticker);

    default Optional<AssetFundamentals> fetchGlobalSnapshot(String ticker) {
        return Optional.empty();
    }

    default Optional<Double> getOfficialCdiPct() {
        return Optional.empty();
    }

    default Optional<MacroRates> getOfficialMacroRates() {
        return Optional.empty();
    }

    default List<FundamentusStockRow> fetchFundamentusStocksTable() {
        return List.of();
    }

    default List<FundamentusFiiRow> fetchFundamentusFiisTable() {
        return List.of();
    }

    default List<BrapiListRow> fetchBrapiQuoteList(String type) {
        return List.of();
    }

    default boolean isMarketEnabled() {
        return false;
    }
}
