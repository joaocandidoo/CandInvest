package com.candivest.application;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.MarketCatalogItem;
import com.candivest.domain.model.NoticiaItem;
import com.candivest.domain.model.NoticiasResponse;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.domain.model.TipoAtivo;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.MarketCatalogRepository;
import com.candivest.infrastructure.persistence.NoticiasCacheRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class NoticiasService {

    private static final Logger log = LoggerFactory.getLogger(NoticiasService.class);

    public static final String CHAVE_MERCADO = "MERCADO_GERAL";
    public static final String CHAVE_B3 = "ESCOPO_B3";
    public static final String CHAVE_GLOBAL = "ESCOPO_GLOBAL";
    public static final String CHAVE_MACRO = "ESCOPO_MACRO";
    public static final Duration TTL_MERCADO = Duration.ofMinutes(45);
    public static final Duration TTL_ATIVO = Duration.ofHours(2);
    public static final Duration RETENTION_DAYS = Duration.ofDays(7);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(4);

    private static final int MAX_MERCADO_ITEMS = 10;
    private static final int MAX_ATIVO_ITEMS = 8;
    private static final int MAX_ON_DEMAND_ITEMS = 12;
    private static final int DEFAULT_FILTER_LIMIT = 20;
    private static final int MAX_FILTER_LIMIT = 50;
    private static final int MAX_PORTFOLIO_LIVE_FETCHES = 4;

    private static final String MARKET_QUERY =
            "mercado financeiro OR Ibovespa OR B3 OR Selic OR Wall Street";
    private static final String B3_SCOPE_QUERY =
            "B3 OR Ibovespa OR acoes brasileiras OR FIIs OR dividendos B3";
    private static final String GLOBAL_SCOPE_QUERY =
            "Wall Street OR S&P 500 OR Nasdaq OR Federal Reserve OR bolsas globais";
    private static final String MACRO_SCOPE_QUERY =
            "Selic OR Copom OR IPCA OR inflacao Brasil OR PIB OR juros Fed";

    private static final String GOOGLE_NEWS_PT_BR =
            "https://news.google.com/rss/search?q=%s&hl=pt-BR&gl=BR&ceid=BR:pt-419";
    private static final String GOOGLE_NEWS_EN_US =
            "https://news.google.com/rss/search?q=%s&hl=en-US&gl=US&ceid=US:en";

    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
    private static final Pattern NON_ALNUM_PATTERN = Pattern.compile("[^a-z0-9\\s]");
    private static final Pattern B3_TICKER_EXACT = Pattern.compile("^[A-Z]{4}(?:3|4|5|6|11|33|34)$");
    private static final Pattern CORPORATE_SUFFIX_PATTERN = Pattern.compile(
            "(?i)\\b(s\\.?a\\.?|s/a|ltda\\.?|inc\\.?|corp\\.?|corporation|co\\.?|ltd\\.?|plc|llc|n\\.?v\\.?|holdings?|"
                    + "fundo de investimento imobiliario|fundo de investimento|fii|fic fi|fi|etf|on|pn|pna|pnb|unt|nm|n1|n2|ed|ej)\\b"
    );
    private static final Set<String> STOP_TOKENS = Set.of(
            "de", "da", "do", "dos", "das", "the", "and", "for", "com", "cia", "companhia", "grupo", "fundo", "trust", "real", "estate"
    );
    private static final Set<String> MACRO_KEYWORDS = Set.of(
            "selic", "copom", "ipca", "inflacao", "pib", "juros", "fed", "federal reserve", "ntn",
            "dolar", "cambio", "fiscal", "banco central", "tesouro", "macro", "recessao", "desemprego"
    );
    private static final Set<String> GLOBAL_KEYWORDS = Set.of(
            "wall street", "nasdaq", "s&p", "sp 500", "dow jones", "eua", "estados unidos", "fed",
            "federal reserve", "treasury", "usd", "global", "europa", "china", "nyse", "exterior"
    );
    private static final Set<String> B3_KEYWORDS = Set.of(
            "b3", "ibovespa", "ibov", "fii", "fiis", "bdr", "acao", "acoes", "petrobras", "vale",
            "itau", "bradesco", "banco do brasil", "dividendos", "brasil"
    );

    @FunctionalInterface
    public interface RssFetcher {
        Optional<String> fetch(String url);
    }

    public record NewsFilter(
            String query,
            String ticker,
            String scope,
            String period,
            String date,
            boolean forceRefresh,
            int limit
    ) {
        public static NewsFilter of(
                String query,
                String ticker,
                String scope,
                String period,
                String date,
                boolean forceRefresh,
                int limit
        ) {
            return new NewsFilter(query, ticker, scope, period, date, forceRefresh, limit);
        }
    }

    private record AssetMeta(String cleanName, boolean isGlobal) {}

    private final NoticiasCacheRepository cacheRepository;
    private final MarketCatalogRepository catalogRepository;
    private final FundamentalRepository fundamentalRepository;
    private final boolean marketEnabled;
    private final Clock clock;
    private final RssFetcher rssFetcher;
    private final Supplier<Set<String>> portfolioTickersSupplier;

    @Autowired
    public NoticiasService(
            NoticiasCacheRepository cacheRepository,
            MarketCatalogRepository catalogRepository,
            FundamentalRepository fundamentalRepository,
            PortfolioService portfolioService,
            @Value("${candivest.market.enabled:true}") boolean marketEnabled
    ) {
        this(
                cacheRepository,
                catalogRepository,
                fundamentalRepository,
                marketEnabled,
                Clock.systemUTC(),
                defaultHttpFetcher(),
                () -> extractPortfolioTickers(portfolioService)
        );
    }

    public NoticiasService(
            NoticiasCacheRepository cacheRepository,
            MarketCatalogRepository catalogRepository,
            FundamentalRepository fundamentalRepository,
            boolean marketEnabled,
            Clock clock,
            RssFetcher rssFetcher
    ) {
        this(cacheRepository, catalogRepository, fundamentalRepository, marketEnabled, clock, rssFetcher, Set::of);
    }

    public NoticiasService(
            NoticiasCacheRepository cacheRepository,
            MarketCatalogRepository catalogRepository,
            FundamentalRepository fundamentalRepository,
            boolean marketEnabled,
            Clock clock,
            RssFetcher rssFetcher,
            Supplier<Set<String>> portfolioTickersSupplier
    ) {
        this.cacheRepository = cacheRepository;
        this.catalogRepository = catalogRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.marketEnabled = marketEnabled;
        this.clock = clock;
        this.rssFetcher = rssFetcher;
        this.portfolioTickersSupplier = portfolioTickersSupplier == null ? Set::of : portfolioTickersSupplier;
    }

    private static Set<String> extractPortfolioTickers(PortfolioService portfolioService) {
        if (portfolioService == null) {
            return Set.of();
        }
        try {
            PortfolioSummary summary = portfolioService.getConsolidatedPortfolio(null);
            return summary.assets().stream()
                    .map(AssetReport::ticker)
                    .map(B3MarketDataClient::normalizeTicker)
                    .filter(t -> !t.isBlank())
                    .collect(Collectors.toCollection(LinkedHashSet::new));
        } catch (RuntimeException e) {
            log.warn("Falha ao consultar ativos da carteira para filtro de noticias: {}", e.getMessage());
            return Set.of();
        }
    }

    private static RssFetcher defaultHttpFetcher() {
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(HTTP_TIMEOUT)
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        return url -> {
            try {
                HttpRequest req = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(HTTP_TIMEOUT)
                        .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) CandInvest/1.0")
                        .header("Accept", "application/rss+xml, application/xml, text/xml;q=0.9, */*;q=0.8")
                        .GET()
                        .build();
                HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (resp.statusCode() >= 200 && resp.statusCode() < 300 && resp.body() != null && !resp.body().isBlank()) {
                    return Optional.of(resp.body());
                }
                log.warn("Feed RSS retornou status HTTP {} para URL {}", resp.statusCode(), url);
                return Optional.empty();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Consulta RSS interrompida para URL {}: {}", url, e.getMessage());
                return Optional.empty();
            } catch (IOException | IllegalArgumentException e) {
                log.warn("Falha ao consultar feed RSS ({}): {}", url, e.getMessage());
                return Optional.empty();
            }
        };
    }

    public NoticiasResponse obterNoticiasMercado(boolean forcar) {
        Instant now = clock.instant();
        List<NoticiaItem> cached = cacheRepository.findByChave(CHAVE_MERCADO);
        Optional<Instant> latestFetch = cacheRepository.findLatestColetadoEm(CHAVE_MERCADO);

        if (!forcar && isFresh(latestFetch, now, TTL_MERCADO) && !cached.isEmpty()) {
            return new NoticiasResponse(CHAVE_MERCADO, latestFetch.get().toString(), true, cached);
        }

        if (!marketEnabled) {
            return new NoticiasResponse(
                    CHAVE_MERCADO,
                    latestFetch.map(Instant::toString).orElse(now.toString()),
                    true,
                    cached
            );
        }

        String url = String.format(GOOGLE_NEWS_PT_BR, encodeQuery(MARKET_QUERY));
        List<NoticiaItem> parsed = fetchRssSafely(url, CHAVE_MERCADO, now);
        List<NoticiaItem> deduped = deduplicateAndSort(parsed, MAX_MERCADO_ITEMS);
        if (!deduped.isEmpty()) {
            cacheRepository.replaceForChaveAndPurgeOld(CHAVE_MERCADO, deduped, now.minus(RETENTION_DAYS));
            return new NoticiasResponse(CHAVE_MERCADO, now.toString(), false, deduped);
        }

        return new NoticiasResponse(
                CHAVE_MERCADO,
                latestFetch.map(Instant::toString).orElse(now.toString()),
                true,
                cached
        );
    }

    public NoticiasResponse obterNoticiasAtivo(String rawTicker, boolean forcar) {
        String ticker = B3MarketDataClient.normalizeTicker(rawTicker);
        Instant now = clock.instant();
        if (ticker.isBlank()) {
            return new NoticiasResponse("", now.toString(), true, List.of());
        }

        List<NoticiaItem> cached = cacheRepository.findByChave(ticker);
        Optional<Instant> latestFetch = cacheRepository.findLatestColetadoEm(ticker);

        if (!forcar && isFresh(latestFetch, now, TTL_ATIVO) && !cached.isEmpty()) {
            return new NoticiasResponse(ticker, latestFetch.get().toString(), true, cached);
        }

        if (!marketEnabled) {
            return new NoticiasResponse(
                    ticker,
                    latestFetch.map(Instant::toString).orElse(now.toString()),
                    true,
                    cached
            );
        }

        AssetMeta meta = resolveAssetMeta(ticker);
        List<NoticiaItem> collected = new ArrayList<>();
        boolean anyFetchSucceeded = fetchAssetFeed(ticker, meta.cleanName(), false, now, collected);

        List<NoticiaItem> filtered = filterRelevantForAsset(collected, ticker, meta.cleanName());
        if (meta.isGlobal() && filtered.size() < 4) {
            if (fetchAssetFeed(ticker, meta.cleanName(), true, now, collected)) {
                anyFetchSucceeded = true;
            }
            filtered = filterRelevantForAsset(collected, ticker, meta.cleanName());
        }

        List<NoticiaItem> finalItems = deduplicateAndSort(filtered, MAX_ATIVO_ITEMS);
        if (!finalItems.isEmpty()) {
            cacheRepository.replaceForChaveAndPurgeOld(ticker, finalItems, now.minus(RETENTION_DAYS));
            return new NoticiasResponse(ticker, now.toString(), false, finalItems);
        }

        if (anyFetchSucceeded && cached.isEmpty()) {
            cacheRepository.purgeOlderThan(now.minus(RETENTION_DAYS));
            return new NoticiasResponse(ticker, now.toString(), false, List.of());
        }

        return new NoticiasResponse(
                ticker,
                latestFetch.map(Instant::toString).orElse(now.toString()),
                true,
                cached
        );
    }

    public NoticiasResponse buscarNoticias(NewsFilter filter) {
        Instant now = clock.instant();
        String scope = normalizeScope(filter.scope());
        String period = normalizePeriod(filter.period());
        Optional<LocalDate> targetDate = parseDate(filter.date());
        int limit = filter.limit() > 0 ? Math.min(filter.limit(), MAX_FILTER_LIMIT) : DEFAULT_FILTER_LIMIT;

        String rawTicker = filter.ticker() == null ? "" : filter.ticker().trim();
        String rawQuery = filter.query() == null ? "" : filter.query().trim();
        String effectiveTicker = resolveEffectiveTicker(rawTicker, rawQuery);
        String effectiveQuery = (!effectiveTicker.isBlank() && rawTicker.isBlank()) ? "" : rawQuery;

        Set<String> portfolioTickers = "CARTEIRA".equals(scope) ? portfolioTickersSupplier.get() : Set.of();
        boolean fetchedLive = populateCacheOnDemand(
                effectiveTicker, effectiveQuery, scope, period, targetDate, portfolioTickers, filter.forceRefresh(), now
        );

        List<NoticiaItem> pool = loadCandidatePool(effectiveTicker);
        List<NoticiaItem> filtered = pool.stream()
                .filter(item -> matchesScope(item, scope, portfolioTickers))
                .filter(item -> matchesTickerOrQuery(item, effectiveTicker, effectiveQuery))
                .filter(item -> matchesDateOrPeriod(item, targetDate, period, now))
                .toList();

        List<NoticiaItem> finalItems = deduplicateAndSort(filtered, limit);
        String chaveResumo = buildResponseKey(effectiveTicker, effectiveQuery, scope);
        String atualizadaEm = finalItems.isEmpty() ? now.toString() : finalItems.get(0).coletadoEm();
        return new NoticiasResponse(chaveResumo, atualizadaEm, !fetchedLive, finalItems);
    }

    private boolean populateCacheOnDemand(
            String ticker,
            String query,
            String scope,
            String period,
            Optional<LocalDate> targetDate,
            Set<String> portfolioTickers,
            boolean forceRefresh,
            Instant now
    ) {
        if (!ticker.isBlank()) {
            NoticiasResponse resp = obterNoticiasAtivo(ticker, forceRefresh);
            return !resp.doCache();
        }
        if (!query.isBlank()) {
            return fetchFreeTermOnDemandIfNeeded(query, scope, period, targetDate, forceRefresh, now);
        }
        if ("CARTEIRA".equals(scope)) {
            return fetchPortfolioOnDemandIfNeeded(portfolioTickers, forceRefresh, now);
        }
        if ("B3".equals(scope) || "GLOBAL".equals(scope) || "MACRO".equals(scope)) {
            return fetchScopeOnDemandIfNeeded(scope, forceRefresh, now);
        }
        NoticiasResponse resp = obterNoticiasMercado(forceRefresh);
        return !resp.doCache();
    }

    private boolean fetchFreeTermOnDemandIfNeeded(
            String query,
            String scope,
            String period,
            Optional<LocalDate> targetDate,
            boolean forceRefresh,
            Instant now
    ) {
        if (!marketEnabled) {
            return false;
        }
        String cacheKey = buildQueryCacheKey(query);
        Optional<Instant> latestFetch = cacheRepository.findLatestColetadoEm(cacheKey);
        if (!forceRefresh && isFresh(latestFetch, now, TTL_ATIVO)) {
            return false;
        }

        List<NoticiaItem> existingMatches = cacheRepository.findAll().stream()
                .filter(item -> matchesTickerOrQuery(item, "", query))
                .filter(item -> matchesDateOrPeriod(item, targetDate, period, now))
                .toList();
        if (!forceRefresh && !existingMatches.isEmpty() && hasRecentCollectedItem(existingMatches, now, TTL_ATIVO)) {
            return false;
        }

        String rssQuery = buildFreeTermRssQuery(query, scope);
        String url = String.format(GOOGLE_NEWS_PT_BR, encodeQuery(rssQuery));
        List<NoticiaItem> parsed = fetchRssSafely(url, cacheKey, now);
        List<NoticiaItem> deduped = deduplicateAndSort(parsed, MAX_ON_DEMAND_ITEMS);
        if (!deduped.isEmpty()) {
            cacheRepository.saveWithoutDuplicateUrls(cacheKey, deduped, now.minus(RETENTION_DAYS));
            return true;
        }
        return false;
    }

    private boolean fetchPortfolioOnDemandIfNeeded(Set<String> portfolioTickers, boolean forceRefresh, Instant now) {
        if (!marketEnabled || portfolioTickers.isEmpty()) {
            return false;
        }
        boolean fetchedAny = false;
        int fetchedCount = 0;
        for (String ticker : portfolioTickers) {
            if (fetchedCount >= MAX_PORTFOLIO_LIVE_FETCHES) {
                break;
            }
            Optional<Instant> latest = cacheRepository.findLatestColetadoEm(ticker);
            if (forceRefresh || !isFresh(latest, now, TTL_ATIVO)) {
                NoticiasResponse resp = obterNoticiasAtivo(ticker, forceRefresh);
                fetchedCount++;
                if (!resp.doCache()) {
                    fetchedAny = true;
                }
            }
        }
        return fetchedAny;
    }

    private boolean fetchScopeOnDemandIfNeeded(String scope, boolean forceRefresh, Instant now) {
        if (!marketEnabled) {
            return false;
        }
        String scopeKey = switch (scope) {
            case "B3" -> CHAVE_B3;
            case "GLOBAL" -> CHAVE_GLOBAL;
            case "MACRO" -> CHAVE_MACRO;
            default -> CHAVE_MERCADO;
        };
        Optional<Instant> latest = cacheRepository.findLatestColetadoEm(scopeKey);
        if (!forceRefresh && isFresh(latest, now, TTL_MERCADO)) {
            return false;
        }
        String rssQuery = switch (scope) {
            case "B3" -> B3_SCOPE_QUERY;
            case "GLOBAL" -> GLOBAL_SCOPE_QUERY;
            case "MACRO" -> MACRO_SCOPE_QUERY;
            default -> MARKET_QUERY;
        };
        String url = String.format(GOOGLE_NEWS_PT_BR, encodeQuery(rssQuery));
        List<NoticiaItem> parsed = fetchRssSafely(url, scopeKey, now);
        List<NoticiaItem> deduped = deduplicateAndSort(parsed, MAX_ON_DEMAND_ITEMS);
        if (!deduped.isEmpty()) {
            cacheRepository.saveWithoutDuplicateUrls(scopeKey, deduped, now.minus(RETENTION_DAYS));
            return true;
        }
        return false;
    }

    private List<NoticiaItem> loadCandidatePool(String ticker) {
        if (!ticker.isBlank()) {
            List<NoticiaItem> byTicker = cacheRepository.findByChave(ticker);
            List<NoticiaItem> all = cacheRepository.findAll();
            List<NoticiaItem> combined = new ArrayList<>(byTicker.size() + all.size());
            combined.addAll(byTicker);
            combined.addAll(all);
            return combined;
        }
        return cacheRepository.findAll();
    }

    private boolean fetchAssetFeed(
            String ticker,
            String cleanName,
            boolean english,
            Instant now,
            List<NoticiaItem> collector
    ) {
        String query = buildAssetQuery(ticker, cleanName, english);
        String template = english ? GOOGLE_NEWS_EN_US : GOOGLE_NEWS_PT_BR;
        String url = String.format(template, encodeQuery(query));
        try {
            Optional<String> xmlOpt = rssFetcher.fetch(url);
            if (xmlOpt.isPresent()) {
                collector.addAll(parseRssXml(xmlOpt.get(), ticker, now));
                return true;
            }
        } catch (RuntimeException e) {
            log.warn("Falha ao buscar feed RSS do ativo '{}': {}", ticker, e.getMessage());
        }
        return false;
    }

    private List<NoticiaItem> fetchRssSafely(String url, String chave, Instant now) {
        try {
            Optional<String> xmlOpt = rssFetcher.fetch(url);
            return xmlOpt.map(xml -> parseRssXml(xml, chave, now)).orElse(List.of());
        } catch (RuntimeException e) {
            log.warn("Falha ao buscar feed RSS para chave '{}': {}", chave, e.getMessage());
            return List.of();
        }
    }

    private boolean matchesScope(NoticiaItem item, String scope, Set<String> portfolioTickers) {
        if ("TODOS".equals(scope)) {
            return true;
        }
        String chave = item.chave() == null ? "" : item.chave().toUpperCase(Locale.ROOT);
        String haystack = normalizeForMatch(item.titulo() + " " + item.resumo());

        return switch (scope) {
            case "CARTEIRA" -> matchesPortfolioScope(chave, haystack, portfolioTickers);
            case "B3" -> CHAVE_B3.equals(chave)
                    || isB3AssetKey(chave)
                    || containsAnyKeyword(haystack, B3_KEYWORDS);
            case "GLOBAL" -> CHAVE_GLOBAL.equals(chave)
                    || isGlobalAssetKey(chave)
                    || containsAnyKeyword(haystack, GLOBAL_KEYWORDS);
            case "MACRO" -> CHAVE_MACRO.equals(chave)
                    || CHAVE_MERCADO.equals(chave)
                    || containsAnyKeyword(haystack, MACRO_KEYWORDS);
            default -> true;
        };
    }

    private boolean matchesPortfolioScope(String chave, String haystack, Set<String> portfolioTickers) {
        if (portfolioTickers.isEmpty()) {
            return false;
        }
        if (portfolioTickers.contains(chave)) {
            return true;
        }
        for (String ticker : portfolioTickers) {
            String normTicker = normalizeForMatch(ticker);
            if (normTicker.length() >= 3 && Pattern.compile("(?<![a-z0-9])" + Pattern.quote(normTicker) + "(?![a-z0-9])")
                    .matcher(haystack).find()) {
                return true;
            }
        }
        return false;
    }

    private boolean isB3AssetKey(String chave) {
        if (chave.isBlank() || chave.startsWith("ESCOPO_") || chave.startsWith("QUERY:") || CHAVE_MERCADO.equals(chave)) {
            return false;
        }
        return B3_TICKER_EXACT.matcher(chave).matches();
    }

    private boolean isGlobalAssetKey(String chave) {
        if (chave.isBlank() || chave.startsWith("ESCOPO_") || chave.startsWith("QUERY:") || CHAVE_MERCADO.equals(chave)) {
            return false;
        }
        return !B3_TICKER_EXACT.matcher(chave).matches() && resolveAssetMeta(chave).isGlobal();
    }

    private boolean matchesTickerOrQuery(NoticiaItem item, String ticker, String query) {
        if (!ticker.isBlank()) {
            if (ticker.equalsIgnoreCase(item.chave())) {
                return true;
            }
            AssetMeta meta = resolveAssetMeta(ticker);
            if (!filterRelevantForAsset(List.of(item), ticker, meta.cleanName()).isEmpty()) {
                return true;
            }
            return false;
        }
        if (query.isBlank()) {
            return true;
        }
        String normQuery = normalizeForMatch(query);
        if (normQuery.isBlank()) {
            return true;
        }
        String haystack = normalizeForMatch(item.titulo() + " " + item.resumo() + " " + item.fonte() + " " + item.chave());
        if (haystack.contains(normQuery)) {
            return true;
        }
        List<String> tokens = extractQueryTokens(normQuery);
        if (tokens.isEmpty()) {
            return true;
        }
        for (String token : tokens) {
            if (!haystack.contains(token)) {
                return false;
            }
        }
        return true;
    }

    private boolean matchesDateOrPeriod(NoticiaItem item, Optional<LocalDate> targetDate, String period, Instant now) {
        Optional<Instant> pubOpt = parseStoredInstant(item.publicadoEm());
        if (pubOpt.isEmpty()) {
            return targetDate.isEmpty() && "TODOS".equals(period);
        }
        Instant published = pubOpt.get();
        ZoneId zone = clock.getZone();

        if (targetDate.isPresent()) {
            return published.atZone(zone).toLocalDate().equals(targetDate.get());
        }
        return switch (period) {
            case "HOJE" -> published.atZone(zone).toLocalDate().equals(now.atZone(zone).toLocalDate());
            case "24H" -> !published.isBefore(now.minus(Duration.ofHours(24)));
            case "7D" -> !published.isBefore(now.minus(Duration.ofDays(7)));
            case "30D" -> !published.isBefore(now.minus(Duration.ofDays(30)));
            default -> true;
        };
    }

    private String resolveEffectiveTicker(String rawTicker, String rawQuery) {
        if (!rawTicker.isBlank()) {
            return B3MarketDataClient.normalizeTicker(rawTicker);
        }
        if (rawQuery.isBlank() || rawQuery.contains(" ")) {
            return "";
        }
        String candidate = B3MarketDataClient.normalizeTicker(rawQuery);
        if (B3_TICKER_EXACT.matcher(candidate).matches()) {
            return candidate;
        }
        if (catalogRepository.findByTicker(candidate).isPresent()
                || fundamentalRepository.findAllAsMap().containsKey(candidate)) {
            return candidate;
        }
        return "";
    }

    private static String normalizeScope(String rawScope) {
        if (rawScope == null || rawScope.isBlank()) {
            return "TODOS";
        }
        String upper = rawScope.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "CARTEIRA", "PORTFOLIO" -> "CARTEIRA";
            case "B3", "BRASIL", "ACOES", "FIIS" -> "B3";
            case "GLOBAL", "EUA", "INTERNACIONAL" -> "GLOBAL";
            case "MACRO", "ECONOMIA", "MERCADO" -> "MACRO";
            default -> "TODOS";
        };
    }

    private static String normalizePeriod(String rawPeriod) {
        if (rawPeriod == null || rawPeriod.isBlank()) {
            return "TODOS";
        }
        String upper = rawPeriod.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "HOJE", "TODAY" -> "HOJE";
            case "24H", "1D" -> "24H";
            case "7D", "SEMANA" -> "7D";
            case "30D", "MES" -> "30D";
            default -> "TODOS";
        };
    }

    private static Optional<LocalDate> parseDate(String rawDate) {
        if (rawDate == null || rawDate.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(rawDate.trim()));
        } catch (DateTimeParseException e) {
            log.warn("Formato de data invalido para filtro de noticias (esperado YYYY-MM-DD): {}", rawDate);
            return Optional.empty();
        }
    }

    private static Optional<Instant> parseStoredInstant(String rawIso) {
        if (rawIso == null || rawIso.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(rawIso.trim()));
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }

    private static boolean hasRecentCollectedItem(List<NoticiaItem> items, Instant now, Duration ttl) {
        for (NoticiaItem item : items) {
            Optional<Instant> collected = parseStoredInstant(item.coletadoEm());
            if (isFresh(collected, now, ttl)) {
                return true;
            }
        }
        return false;
    }

    private static String buildQueryCacheKey(String query) {
        String norm = normalizeForMatch(query).replace(' ', '_');
        if (norm.length() > 40) {
            norm = norm.substring(0, 40);
        }
        return "QUERY:" + norm.toUpperCase(Locale.ROOT);
    }

    private static String buildFreeTermRssQuery(String query, String scope) {
        String context = switch (scope) {
            case "B3" -> "(B3 OR Ibovespa OR acoes OR FIIs)";
            case "GLOBAL" -> "(Wall Street OR bolsas globais OR mercado financeiro)";
            case "MACRO" -> "(economia OR juros OR inflacao OR mercado financeiro)";
            default -> "(mercado financeiro OR B3 OR economia OR investimentos)";
        };
        return "\"" + query.trim() + "\" " + context;
    }

    private static String buildResponseKey(String ticker, String query, String scope) {
        if (!ticker.isBlank()) {
            return ticker;
        }
        if (!query.isBlank()) {
            return buildQueryCacheKey(query);
        }
        return "TODOS".equals(scope) ? CHAVE_MERCADO : "ESCOPO_" + scope;
    }

    private static boolean containsAnyKeyword(String haystack, Set<String> keywords) {
        for (String kw : keywords) {
            if (haystack.contains(kw)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> extractQueryTokens(String normalizedQuery) {
        List<String> tokens = new ArrayList<>();
        for (String part : normalizedQuery.split("\\s+")) {
            if (part.length() >= 2 && !STOP_TOKENS.contains(part)) {
                tokens.add(part);
            }
        }
        return tokens;
    }

    private static boolean isFresh(Optional<Instant> latestFetch, Instant now, Duration ttl) {
        if (latestFetch.isEmpty()) {
            return false;
        }
        Instant fetched = latestFetch.get();
        return !fetched.isAfter(now) && Duration.between(fetched, now).compareTo(ttl) < 0;
    }

    private AssetMeta resolveAssetMeta(String ticker) {
        Optional<MarketCatalogItem> catOpt = catalogRepository.findByTicker(ticker);
        if (catOpt.isPresent()) {
            MarketCatalogItem item = catOpt.get();
            boolean global = item.tipoAtivo() == TipoAtivo.GLOBAL || "USD".equalsIgnoreCase(item.moeda());
            return new AssetMeta(cleanCompanyName(item.name(), ticker), global);
        }
        AssetFundamentals fund = fundamentalRepository.findAllAsMap().get(ticker);
        if (fund != null) {
            boolean global = fund.assetType().isGlobal() || "USD".equalsIgnoreCase(fund.moeda());
            return new AssetMeta(cleanCompanyName(fund.name(), ticker), global);
        }
        return new AssetMeta("", B3MarketDataClient.isGlobalTicker(ticker));
    }

    static String cleanCompanyName(String rawName, String ticker) {
        if (rawName == null || rawName.isBlank()) {
            return "";
        }
        String cleaned = rawName.trim();
        if (cleaned.equalsIgnoreCase(ticker)) {
            return "";
        }
        cleaned = cleaned.replaceAll("\\([^)]*\\)", " ");
        cleaned = CORPORATE_SUFFIX_PATTERN.matcher(cleaned).replaceAll(" ");
        cleaned = WHITESPACE_PATTERN.matcher(cleaned).replaceAll(" ").trim();
        if (cleaned.endsWith("-") || cleaned.endsWith(",")) {
            cleaned = cleaned.substring(0, cleaned.length() - 1).trim();
        }
        if (cleaned.length() < 3 || cleaned.equalsIgnoreCase(ticker)) {
            return "";
        }
        return cleaned;
    }

    static String buildAssetQuery(String ticker, String cleanName, boolean english) {
        boolean hasName = cleanName != null && !cleanName.isBlank();
        if (hasName) {
            String base = "\"" + ticker + "\" OR \"" + cleanName + "\"";
            if (ticker.length() <= 2) {
                return english
                        ? "(\"" + cleanName + "\" OR \"" + ticker + " stock\")"
                        : "(\"" + cleanName + "\" OR \"" + ticker + " acoes\")";
            }
            return base;
        }
        return english
                ? "\"" + ticker + "\" (stock OR shares OR earnings)"
                : "\"" + ticker + "\" (acoes OR B3 OR FII OR dividendos)";
    }

    static List<NoticiaItem> filterRelevantForAsset(List<NoticiaItem> items, String ticker, String cleanName) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        String normTicker = normalizeForMatch(ticker);
        String normFullName = normalizeForMatch(cleanName);
        List<String> nameTokens = extractSignificantTokens(normFullName);

        Pattern tickerWordPattern = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(normTicker) + "(?![a-z0-9])");

        List<NoticiaItem> matched = new ArrayList<>();
        for (NoticiaItem item : items) {
            String haystack = normalizeForMatch(item.titulo() + " " + item.resumo());
            if (haystack.isBlank()) {
                continue;
            }
            boolean matchesTicker = normTicker.length() >= 3 && tickerWordPattern.matcher(haystack).find();
            boolean matchesFullName = !normFullName.isBlank() && normFullName.length() >= 4 && haystack.contains(normFullName);
            boolean matchesTokens = matchesNameTokens(haystack, nameTokens);

            if (matchesTicker || matchesFullName || matchesTokens) {
                matched.add(item);
            }
        }
        return matched;
    }

    private static boolean matchesNameTokens(String haystack, List<String> nameTokens) {
        if (nameTokens.isEmpty()) {
            return false;
        }
        if (nameTokens.size() == 1) {
            String tok = nameTokens.get(0);
            return tok.length() >= 4
                    && Pattern.compile("(?<![a-z0-9])" + Pattern.quote(tok) + "(?![a-z0-9])").matcher(haystack).find();
        }
        int hits = 0;
        for (String tok : nameTokens) {
            if (Pattern.compile("(?<![a-z0-9])" + Pattern.quote(tok) + "(?![a-z0-9])").matcher(haystack).find()) {
                hits++;
            }
        }
        return hits >= Math.min(2, nameTokens.size());
    }

    private static List<String> extractSignificantTokens(String normalizedName) {
        if (normalizedName == null || normalizedName.isBlank()) {
            return List.of();
        }
        List<String> tokens = new ArrayList<>();
        for (String part : normalizedName.split("\\s+")) {
            if (part.length() >= 3 && !STOP_TOKENS.contains(part)) {
                tokens.add(part);
            }
        }
        return tokens;
    }

    public List<NoticiaItem> parseRssXml(String xml, String chave, Instant coletadoEm) {
        if (xml == null || xml.isBlank()) {
            return List.of();
        }
        try {
            DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
            dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
            dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            dbf.setXIncludeAware(false);
            dbf.setExpandEntityReferences(false);

            DocumentBuilder builder = dbf.newDocumentBuilder();
            Document doc = builder.parse(new InputSource(new StringReader(xml)));
            NodeList itemNodes = doc.getElementsByTagName("item");

            List<NoticiaItem> results = new ArrayList<>();
            String coletadoIso = coletadoEm.toString();

            for (int i = 0; i < itemNodes.getLength(); i++) {
                Node node = itemNodes.item(i);
                if (node.getNodeType() != Node.ELEMENT_NODE) {
                    continue;
                }
                parseRssElement((Element) node, chave, coletadoEm, coletadoIso).ifPresent(results::add);
            }
            return results;
        } catch (ParserConfigurationException | SAXException | IOException e) {
            log.warn("XML RSS rejeitado ou malformado para chave '{}': {}", chave, e.getMessage());
            return List.of();
        }
    }

    private static Optional<NoticiaItem> parseRssElement(
            Element el,
            String chave,
            Instant coletadoEm,
            String coletadoIso
    ) {
        String rawTitle = getChildText(el, "title");
        String url = getChildText(el, "link");
        String sourceTag = getChildText(el, "source");
        String pubDateRaw = getChildText(el, "pubDate");
        String descRaw = getChildText(el, "description");

        if (rawTitle.isBlank() || !isSafeHttpUrl(url)) {
            return Optional.empty();
        }

        String fonte = sourceTag;
        String titulo = rawTitle;
        int sepIdx = rawTitle.lastIndexOf(" - ");
        if (sepIdx > 10 && sepIdx < rawTitle.length() - 3) {
            String trailing = rawTitle.substring(sepIdx + 3).trim();
            if (fonte.isBlank() || trailing.equalsIgnoreCase(fonte)) {
                fonte = trailing;
                titulo = rawTitle.substring(0, sepIdx).trim();
            }
        }
        if (fonte.isBlank()) {
            fonte = "Google News";
        }

        String resumo = cleanDescription(descRaw, titulo, fonte);
        String publicadoIso = parsePubDateToIso(pubDateRaw, coletadoEm);
        return Optional.of(new NoticiaItem(chave, titulo, fonte, url.trim(), resumo, publicadoIso, coletadoIso));
    }

    private static List<NoticiaItem> deduplicateAndSort(List<NoticiaItem> items, int maxItems) {
        if (items == null || items.isEmpty()) {
            return List.of();
        }
        List<NoticiaItem> sorted = new ArrayList<>(items);
        sorted.sort(Comparator.comparing(NoticiaItem::publicadoEm, Comparator.nullsLast(Comparator.reverseOrder())));

        Map<String, NoticiaItem> byTitleKey = new LinkedHashMap<>();
        Set<String> seenUrls = new LinkedHashSet<>();

        for (NoticiaItem item : sorted) {
            String titleKey = normalizeForMatch(item.titulo());
            String urlKey = item.url() == null ? "" : item.url().trim();
            if (titleKey.isBlank() || byTitleKey.containsKey(titleKey) || seenUrls.contains(urlKey)) {
                continue;
            }
            byTitleKey.put(titleKey, item);
            seenUrls.add(urlKey);
            if (byTitleKey.size() >= maxItems) {
                break;
            }
        }
        return new ArrayList<>(byTitleKey.values());
    }

    private static String getChildText(Element parent, String tagName) {
        NodeList list = parent.getElementsByTagName(tagName);
        if (list.getLength() == 0 || list.item(0) == null) {
            return "";
        }
        String text = list.item(0).getTextContent();
        return text == null ? "" : text.trim();
    }

    private static boolean isSafeHttpUrl(String url) {
        if (url == null) return false;
        String lower = url.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    private static String cleanDescription(String rawHtml, String titulo, String fonte) {
        if (rawHtml == null || rawHtml.isBlank()) {
            return "";
        }
        String text = HTML_TAG_PATTERN.matcher(rawHtml).replaceAll(" ");
        text = unescapeBasicEntities(text);
        text = WHITESPACE_PATTERN.matcher(text).replaceAll(" ").trim();
        if (text.isBlank()) {
            return "";
        }
        String normDesc = normalizeForMatch(text);
        String normTitle = normalizeForMatch(titulo);
        String normTitleSource = normalizeForMatch(titulo + " " + fonte);
        if (normDesc.equals(normTitle)
                || normDesc.equals(normTitleSource)
                || (normDesc.startsWith(normTitle) && normDesc.length() <= normTitleSource.length() + 6)) {
            return "";
        }
        if (text.length() > 170) {
            return text.substring(0, 167).trim() + "...";
        }
        return text;
    }

    private static String unescapeBasicEntities(String s) {
        return s.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&apos;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ");
    }

    private static String parsePubDateToIso(String pubDateRaw, Instant fallback) {
        if (pubDateRaw == null || pubDateRaw.isBlank()) {
            return fallback.toString();
        }
        try {
            return ZonedDateTime.parse(pubDateRaw.trim(), DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toInstant()
                    .toString();
        } catch (DateTimeParseException e) {
            try {
                return Instant.parse(pubDateRaw.trim()).toString();
            } catch (DateTimeParseException ignored) {
                return fallback.toString();
            }
        }
    }

    private static String encodeQuery(String q) {
        return URLEncoder.encode(q, StandardCharsets.UTF_8);
    }

    private static String normalizeForMatch(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        String nfd = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        String lower = nfd.toLowerCase(Locale.ROOT);
        String clean = NON_ALNUM_PATTERN.matcher(lower).replaceAll(" ");
        return WHITESPACE_PATTERN.matcher(clean).replaceAll(" ").trim();
    }
}
