package com.candivest.application;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OpportunitiesNowResponse;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.Verdict;
import com.candivest.domain.service.PositionCalculator;
import com.candivest.domain.service.ThesisEngine;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.market.MarketDataProvider;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

// Varre ativos da B3 em tempo real (Oportunidades Agora para COMPRAR imediato + ranking completo do radar para explorar alternativas no chat).
@Service
public class OpportunityScannerService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss");

    private final FundamentalRepository fundamentalRepository;
    private final TradeRepository tradeRepository;
    private final PositionCalculator positionCalculator;
    private final MarketDataProvider marketDataProvider;
    private final ThesisEngine thesisEngine;
    private final RadarProperties radarProperties;

    private volatile CachedRadar cachedFullRadar;

    public OpportunityScannerService(
            FundamentalRepository fundamentalRepository,
            TradeRepository tradeRepository,
            PositionCalculator positionCalculator,
            MarketDataProvider marketDataProvider,
            ThesisEngine thesisEngine,
            RadarProperties radarProperties
    ) {
        this.fundamentalRepository = fundamentalRepository;
        this.tradeRepository = tradeRepository;
        this.positionCalculator = positionCalculator;
        this.marketDataProvider = marketDataProvider;
        this.thesisEngine = thesisEngine;
        this.radarProperties = radarProperties;
    }

    public record RadarCandidate(
            String ticker,
            String name,
            AssetType assetType,
            String sector,
            boolean inPortfolio,
            BigDecimal livePrice,
            String quoteProvider,
            String quoteTimeDisplay,
            BigDecimal dividendYieldPct,
            Verdict verdict,
            int candivestScore,
            BigDecimal applicableCeiling,
            BigDecimal safetyMarginPct,
            BigDecimal pvpRatio,
            BigDecimal spreadOverNtnbPp,
            String shortSummary,
            String risks,
            String catalysts
    ) {}

    public OpportunitiesNowResponse scanNow() {
        Map<String, AssetFundamentals> localMap = fundamentalRepository.findAllAsMap();
        Set<String> tickersToScan = buildUniverse(localMap);
        Set<String> owned = findOwnedTickers();

        List<OpportunitiesNowResponse.OpportunityItem> approved = tickersToScan.parallelStream()
                .map(ticker -> evaluateCandidate(ticker, localMap.get(ticker), owned.contains(ticker), true))
                .filter(Objects::nonNull)
                .filter(c -> c.verdict() == Verdict.COMPRAR)
                .sorted(Comparator.comparingInt(RadarCandidate::candivestScore).reversed())
                .map(c -> new OpportunitiesNowResponse.OpportunityItem(
                        c.ticker(), c.name(), c.assetType(), c.sector(),
                        c.livePrice(), c.quoteProvider(), c.quoteTimeDisplay(),
                        c.applicableCeiling(), c.safetyMarginPct(), c.pvpRatio(),
                        c.spreadOverNtnbPp(), c.candivestScore(), c.shortSummary()
                ))
                .toList();

        ZonedDateTime now = ZonedDateTime.now(ZoneId.systemDefault());
        return new OpportunitiesNowResponse(
                now.toInstant().toString(),
                now.format(TIME_FMT),
                tickersToScan.size(),
                approved.size(),
                approved
        );
    }

    public List<RadarCandidate> scanFullRadar() {
        CachedRadar snap = this.cachedFullRadar;
        if (snap != null && Duration.between(snap.createdAt(), Instant.now()).getSeconds() < 45) {
            return snap.candidates();
        }

        Map<String, AssetFundamentals> localMap = fundamentalRepository.findAllAsMap();
        Set<String> tickersToScan = buildUniverse(localMap);
        Set<String> owned = findOwnedTickers();

        List<RadarCandidate> ranked = tickersToScan.parallelStream()
                .map(ticker -> evaluateCandidate(ticker, localMap.get(ticker), owned.contains(ticker), false))
                .filter(Objects::nonNull)
                .sorted(Comparator
                        .comparingInt((RadarCandidate c) -> verdictRank(c.verdict()))
                        .thenComparing(Comparator.comparingInt(RadarCandidate::candivestScore).reversed()))
                .toList();

        this.cachedFullRadar = new CachedRadar(ranked, Instant.now());
        return ranked;
    }

    private Set<String> buildUniverse(Map<String, AssetFundamentals> localMap) {
        Set<String> tickers = new LinkedHashSet<>(localMap.keySet());
        if (radarProperties.getRadarUniverse() != null) {
            radarProperties.getRadarUniverse().stream()
                    .map(B3MarketDataClient::normalizeTicker)
                    .filter(t -> !t.isBlank())
                    .forEach(tickers::add);
        }
        return tickers;
    }

    private Set<String> findOwnedTickers() {
        return positionCalculator.consolidate(tradeRepository.findAllOrdered())
                .stream()
                .map(PortfolioPosition::ticker)
                .collect(Collectors.toSet());
    }

    private RadarCandidate evaluateCandidate(
            String ticker,
            AssetFundamentals cachedFund,
            boolean inPortfolio,
            boolean forceFreshQuote
    ) {
        AssetFundamentals fund = cachedFund;
        if (fund == null) {
            Optional<AssetFundamentals> liveOpt = marketDataProvider.fetchLiveFundamentals(ticker);
            if (liveOpt.isEmpty()) {
                return null;
            }
            fund = liveOpt.get();
        }

        MarketDataProvider.Quote quote = forceFreshQuote
                ? marketDataProvider.getFreshQuoteNow(ticker, fund.referencePrice())
                : marketDataProvider.getQuote(ticker, fund.referencePrice());

        if (quote.price().signum() <= 0) {
            return null;
        }

        ThesisEvaluation eval = thesisEngine.evaluate(fund, quote.price());
        String quoteClock = ZonedDateTime.ofInstant(Instant.parse(quote.fetchedAtIso()), ZoneId.systemDefault())
                .format(DateTimeFormatter.ofPattern("HH:mm:ss"));

        double dyPctVal = fund.avgDividendPerShare() > 0 && quote.price().doubleValue() > 0
                ? (fund.avgDividendPerShare() / quote.price().doubleValue()) * 100.0
                : fund.dividendYield12m() * 100.0;

        return new RadarCandidate(
                ticker,
                fund.name(),
                fund.assetType(),
                fund.sector(),
                inPortfolio,
                quote.price(),
                quote.provider(),
                quoteClock,
                BigDecimal.valueOf(dyPctVal).setScale(2, RoundingMode.HALF_UP),
                eval.verdict(),
                eval.candivestScore(),
                eval.applicableCeiling(),
                eval.safetyMarginPct(),
                eval.pvpRatio(),
                eval.spreadOverNtnbPp(),
                eval.shortSummary(),
                fund.risks(),
                fund.catalysts()
        );
    }

    private static int verdictRank(Verdict v) {
        return switch (v) {
            case COMPRAR -> 0;
            case AGUARDAR -> 1;
            case CARO -> 2;
            case EVITAR -> 3;
        };
    }

    private record CachedRadar(List<RadarCandidate> candidates, Instant createdAt) {}

    @Component
    @ConfigurationProperties(prefix = "candivest.market")
    public static class RadarProperties {
        private List<String> radarUniverse = List.of();

        public List<String> getRadarUniverse() {
            return radarUniverse;
        }

        public void setRadarUniverse(List<String> radarUniverse) {
            this.radarUniverse = radarUniverse;
        }
    }
}
