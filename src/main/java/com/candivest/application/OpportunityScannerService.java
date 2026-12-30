package com.candivest.application;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OpportunitiesNowResponse;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.TipoAtivo;
import java.util.EnumSet;
import com.candivest.domain.model.Verdict;
import com.candivest.domain.service.PositionCalculator;
import com.candivest.domain.service.ThesisEngine;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.market.MarketDataProvider;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.candivest.infrastructure.security.UserContextHolder;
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
    private final MarketCatalogService marketCatalogService;

    private volatile CachedRadar cachedFullRadar;

    public OpportunityScannerService(
            FundamentalRepository fundamentalRepository,
            TradeRepository tradeRepository,
            PositionCalculator positionCalculator,
            MarketDataProvider marketDataProvider,
            ThesisEngine thesisEngine,
            RadarProperties radarProperties,
            MarketCatalogService marketCatalogService
    ) {
        this.fundamentalRepository = fundamentalRepository;
        this.tradeRepository = tradeRepository;
        this.positionCalculator = positionCalculator;
        this.marketDataProvider = marketDataProvider;
        this.thesisEngine = thesisEngine;
        this.radarProperties = radarProperties;
        this.marketCatalogService = marketCatalogService;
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
            String catalysts,
            String fonteDados,
            List<String> camposFaltantes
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
        Set<String> owned = findOwnedTickers();
        CachedRadar snap = this.cachedFullRadar;
        if (snap != null && Duration.between(snap.createdAt(), Instant.now()).getSeconds() < 45) {
            return snap.candidates().stream()
                    .map(c -> withOwnership(c, owned.contains(c.ticker())))
                    .toList();
        }

        Map<String, AssetFundamentals> localMap = fundamentalRepository.findAllAsMap();
        Set<String> tickersToScan = buildUniverse(localMap);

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

    private static RadarCandidate withOwnership(RadarCandidate c, boolean inPortfolio) {
        if (c.inPortfolio() == inPortfolio) {
            return c;
        }
        return new RadarCandidate(
                c.ticker(), c.name(), c.assetType(), c.sector(), inPortfolio,
                c.livePrice(), c.quoteProvider(), c.quoteTimeDisplay(), c.dividendYieldPct(),
                c.verdict(), c.candivestScore(), c.applicableCeiling(), c.safetyMarginPct(),
                c.pvpRatio(), c.spreadOverNtnbPp(), c.shortSummary(), c.risks(), c.catalysts(),
                c.fonteDados(), c.camposFaltantes()
        );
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
        long userId = UserContextHolder.getUserIdOrDefault(1L);
        return positionCalculator.consolidate(tradeRepository.findAllOrderedByUser(userId))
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
                fund.catalysts(),
                fund.dataSource(),
                eval.camposFaltantes()
        );
    }

    public record AporteItem(
            String ticker, String name, TipoAtivo tipoAtivo, AssetType assetType, String sector,
            boolean inPortfolio, BigDecimal precoAtual, Verdict verdict, int score,
            BigDecimal dyPct, BigDecimal margemSegurancaPct,
            BigDecimal percentualAporte, BigDecimal valorSugerido, int cotasSugeridas,
            String fonteDados, List<String> camposFaltantes
    ) {}

    public record AporteSugestaoResponse(
            BigDecimal valorAporte, List<String> tiposAtivo, String ordenarPor, boolean apenasComprar,
            boolean incluirForaDaCarteira, int qtdOpcoes, int totalElegiveis, int totalRetornado,
            BigDecimal totalDistribuido, String aviso, List<AporteItem> sugestoes
    ) {}

    // Motor de aporte conectado ao market_catalog: filtra por classe -> carteira -> veredito, ordena, limita (qtdOpcoes; 0 = todas)
    // e divide o valor proporcionalmente ao score entre os ativos retornados (soma exata = valor do aporte).
    public AporteSugestaoResponse sugerirAporte(
            BigDecimal valor, List<String> tiposAtivo, Integer qtdOpcoes, String ordenarPor,
            Boolean apenasComprar, Boolean incluirForaDaCarteira
    ) {
        if (valor == null || valor.signum() <= 0) {
            throw new IllegalArgumentException("Informe um valor de aporte maior que zero.");
        }
        EnumSet<TipoAtivo> allowed = MarketCatalogService.parseTiposAtivo(tiposAtivo);

        String sortKey = ordenarPor == null || ordenarPor.isBlank() ? "SCORE" : ordenarPor.trim().toUpperCase();
        if (!Set.of("SCORE", "MARGEM_SEGURANCA", "DY", "RENTABILIDADE", "LIQUIDEZ", "PVP", "PL").contains(sortKey)) {
            throw new IllegalArgumentException("ordenarPor invalido (use SCORE, MARGEM_SEGURANCA, DY, RENTABILIDADE, LIQUIDEZ, PVP ou PL).");
        }
        boolean onlyBuy = apenasComprar == null || apenasComprar;
        boolean outside = incluirForaDaCarteira == null || incluirForaDaCarteira;
        int qtd = qtdOpcoes == null ? 5 : Math.max(0, Math.min(qtdOpcoes, 100));

        List<com.candivest.domain.model.MarketCatalogItem> eligible = marketCatalogService
                .queryForContribution(allowed, onlyBuy, sortKey)
                .stream()
                .filter(c -> outside || c.inPortfolio())
                .filter(c -> c.price() != null && c.price().signum() > 0)
                .toList();

        int totalElegiveis = eligible.size();
        int maxByCents = valor.movePointRight(2).intValue();
        int effectiveLimit = qtd == 0 ? eligible.size() : Math.min(qtd, eligible.size());
        if (maxByCents > 0) {
            effectiveLimit = Math.min(effectiveLimit, maxByCents);
        }
        List<com.candivest.domain.model.MarketCatalogItem> chosen = eligible.subList(0, effectiveLimit);

        List<AporteItem> items = new java.util.ArrayList<>();
        BigDecimal distributed = BigDecimal.ZERO;
        BigDecimal valorScaled = valor.setScale(2, RoundingMode.HALF_UP);
        double totalWeight = chosen.stream().mapToDouble(c -> Math.max(1, c.score())).sum();
        for (int i = 0; i < chosen.size(); i++) {
            var c = chosen.get(i);
            double share = Math.max(1, c.score()) / totalWeight;
            BigDecimal amount = i == chosen.size() - 1
                    ? valorScaled.subtract(distributed).setScale(2, RoundingMode.HALF_UP)
                    : valorScaled.multiply(BigDecimal.valueOf(share)).setScale(2, RoundingMode.HALF_UP);
            if (amount.compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            distributed = distributed.add(amount);
            int cotas = c.price().signum() > 0
                    ? amount.divide(c.price(), 0, RoundingMode.DOWN).intValue() : 0;
            items.add(new AporteItem(
                    c.ticker(), c.name(), c.tipoAtivo(), c.assetType(), c.sector(),
                    c.inPortfolio(), c.price(), c.verdict(), c.score(),
                    c.dyPct() != null ? c.dyPct() : BigDecimal.ZERO,
                    c.margemSegurancaPct() != null ? c.margemSegurancaPct() : BigDecimal.ZERO,
                    BigDecimal.valueOf(share * 100).setScale(2, RoundingMode.HALF_UP), amount, cotas,
                    c.fonteDados(), c.camposFaltantes()));
        }

        String aviso = items.isEmpty() ? "Nenhum ativo elegivel para os filtros informados." : null;
        return new AporteSugestaoResponse(valor.setScale(2, RoundingMode.HALF_UP),
                allowed.stream().map(Enum::name).toList(), sortKey, onlyBuy, outside, qtd,
                totalElegiveis, items.size(), distributed, aviso, items);
    }

    private static int verdictRank(Verdict v) {
        return switch (v) {
            case COMPRAR -> 0;
            case AGUARDAR -> 1;
            case CARO -> 2;
            case INCONCLUSIVO -> 3;
            case EVITAR -> 4;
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
