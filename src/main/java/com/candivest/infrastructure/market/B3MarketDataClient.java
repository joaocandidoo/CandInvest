package com.candivest.infrastructure.market;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.DividendPoint;
import com.candivest.domain.model.PricePoint;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

// Cliente unificado de mercado B3: cotações com cache SQLite, gráficos de 12m (Yahoo Finance) e busca ao vivo de qualquer ticker.
@Component
public class B3MarketDataClient implements MarketDataProvider {

    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Candivest/1.0";
    private static final DateTimeFormatter MONTH_FMT = DateTimeFormatter.ofPattern("MM/yyyy");
    private static final DateTimeFormatter DAY_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private static final Set<String> KNOWN_STOCK_UNITS = Set.of(
            "TAEE11", "SANB11", "SAPR11", "KLBN11", "ALUP11", "ENGI11", "BPAC11", "IGTI11"
    );

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbc;
    private final String brapiBaseUrl;
    private final String brapiToken;
    private final String yahooChartUrl;
    private final long cacheMinutes;
    private final boolean enabled;

    private final Map<String, CachedHistory> historyCache = new ConcurrentHashMap<>();

    public B3MarketDataClient(
            ObjectMapper objectMapper,
            JdbcTemplate jdbc,
            @Value("${candivest.market.brapi-base-url:https://brapi.dev/api/quote}") String brapiBaseUrl,
            @Value("${candivest.market.brapi-token:}") String brapiToken,
            @Value("${candivest.market.yahoo-chart-url:https://query1.finance.yahoo.com/v8/finance/chart}") String yahooChartUrl,
            @Value("${candivest.market.cache-minutes:15}") long cacheMinutes,
            @Value("${candivest.market.enabled:true}") boolean enabled
    ) {
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
        this.brapiBaseUrl = brapiBaseUrl;
        this.brapiToken = brapiToken;
        this.yahooChartUrl = yahooChartUrl;
        this.cacheMinutes = cacheMinutes;
        this.enabled = enabled;
    }

    @Override
    public Quote getQuote(String ticker, double fallbackReferencePrice) {
        String cleanTicker = normalizeTicker(ticker);
        Optional<Quote> cached = findValidCache(cleanTicker);
        if (cached.isPresent()) {
            return cached.get();
        }
        return fetchAndCacheQuote(cleanTicker, fallbackReferencePrice);
    }

    @Override
    public Quote getFreshQuoteNow(String ticker, double fallbackReferencePrice) {
        String cleanTicker = normalizeTicker(ticker);
        return fetchAndCacheQuote(cleanTicker, fallbackReferencePrice);
    }

    private Quote fetchAndCacheQuote(String cleanTicker, double fallbackReferencePrice) {
        String nowIso = Instant.now().toString();
        if (enabled) {
            Optional<BrapiSnapshot> brapi = fetchBrapi(cleanTicker);
            if (brapi.isPresent() && brapi.get().price() > 0) {
                BigDecimal price = scale2(brapi.get().price());
                saveCache(cleanTicker, price, "brapi.dev");
                return new Quote(price, "brapi.dev", nowIso);
            }

            Optional<AssetHistory> yahoo = fetchYahooHistory(cleanTicker);
            if (yahoo.isPresent() && yahoo.get().latestPrice().compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal price = yahoo.get().latestPrice();
                saveCache(cleanTicker, price, "Yahoo B3");
                return new Quote(price, "Yahoo B3", nowIso);
            }
        }

        BigDecimal fallback = scale2(fallbackReferencePrice);
        if (fallback.compareTo(BigDecimal.ZERO) > 0) {
            saveCache(cleanTicker, fallback, "Bigdata.com (snapshot)");
        }
        return new Quote(fallback, "Bigdata.com (snapshot)", nowIso);
    }

    @Override
    public AssetHistory getHistory(String ticker, double fallbackPrice, double fallbackAnnualDividend) {
        String cleanTicker = normalizeTicker(ticker);
        CachedHistory cached = historyCache.get(cleanTicker);
        if (cached != null && Duration.between(cached.fetchedAt(), Instant.now()).toMinutes() < 30) {
            return cached.history();
        }

        if (enabled) {
            Optional<AssetHistory> live = fetchYahooHistory(cleanTicker);
            if (live.isPresent() && !live.get().prices().isEmpty()) {
                historyCache.put(cleanTicker, new CachedHistory(live.get(), Instant.now()));
                return live.get();
            }
        }

        return buildOfflineFallbackHistory(cleanTicker, fallbackPrice, fallbackAnnualDividend);
    }

    @Override
    public Optional<AssetFundamentals> fetchLiveFundamentals(String ticker) {
        String cleanTicker = normalizeTicker(ticker);
        if (!enabled || cleanTicker.isBlank()) {
            return Optional.empty();
        }

        Optional<AssetHistory> yahooOpt = fetchYahooHistory(cleanTicker);
        Optional<BrapiSnapshot> brapiOpt = fetchBrapi(cleanTicker);

        if (yahooOpt.isEmpty() && brapiOpt.isEmpty()) {
            return Optional.empty();
        }

        double price = brapiOpt.map(BrapiSnapshot::price)
                .filter(p -> p > 0)
                .orElseGet(() -> yahooOpt.map(h -> h.latestPrice().doubleValue()).orElse(0.0));
        if (price <= 0) {
            return Optional.empty();
        }

        String name = brapiOpt.map(BrapiSnapshot::longName)
                .filter(s -> s != null && !s.isBlank())
                .orElseGet(() -> yahooOpt.map(AssetHistory::displayName).orElse(cleanTicker));

        double div12m = yahooOpt.map(h -> h.dividends().stream()
                        .mapToDouble(d -> d.amount().doubleValue())
                        .sum())
                .orElse(0.0);
        double dy12m = price > 0 ? div12m / price : 0.0;
        double eps = brapiOpt.map(BrapiSnapshot::eps).orElse(0.0);
        double liquidity = yahooOpt.map(h -> h.dailyLiquidity().doubleValue())
                .filter(v -> v > 0)
                .orElse(5_000_000.0);

        AssetType type = classifyAssetType(cleanTicker, name);
        boolean isFinancial = detectFinancialSector(cleanTicker, name);
        boolean isCyclical = detectCyclical(cleanTicker, name);
        String sector = inferSectorLabel(type, isFinancial, isCyclical);

        // Para ativos buscados ao vivo sem VPA oficial da CVM em cache, usa base neutra sinalizada na fonte.
        double estimatedBookValue = type.isFii() ? price : 0.0;

        String catalysts = type.isFii()
                ? "Renda recorrente isenta para PF na B3; acompanhe relatorio gerencial mensal e indexadores da carteira."
                : "Ativo consultado ao vivo na B3; confira calendario de resultados e distribuicao de proventos.";
        String risks = isCyclical
                ? "Empresa ciclica (regra Peter Lynch): evite decidir apenas por P/L ou dividendo de pico de ciclo."
                : "Dados fundamentalistas de balanco (Div./EBITDA, ROE e VPA CVM) dependem de confirmacao no DFP/Informe Mensal.";

        return Optional.of(new AssetFundamentals(
                cleanTicker,
                name,
                type,
                sector,
                isFinancial,
                isCyclical,
                true,
                price,
                estimatedBookValue,
                eps,
                div12m,
                dy12m,
                0.0,
                0.0,
                0.0,
                1.5,
                0.60,
                false,
                false,
                false,
                false,
                0,
                0.0,
                liquidity,
                0.0,
                0.10,
                0.10,
                catalysts,
                risks,
                "Yahoo Finance + brapi.dev (busca ao vivo B3)",
                LocalDate.now().toString()
        ));
    }

    private Optional<AssetHistory> fetchYahooHistory(String ticker) {
        try {
            String symbol = ticker.endsWith(".SA") ? ticker : ticker + ".SA";
            String url = yahooChartUrl + "/" + symbol + "?range=1y&interval=1mo&events=div";

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("User-Agent", USER_AGENT)
                    .timeout(Duration.ofSeconds(5))
                    .GET()
                    .build();

            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return Optional.empty();
            }

            JsonNode result = objectMapper.readTree(res.body()).path("chart").path("result");
            if (!result.isArray() || result.isEmpty()) {
                return Optional.empty();
            }

            JsonNode node = result.get(0);
            JsonNode meta = node.path("meta");
            double regularPrice = meta.path("regularMarketPrice").asDouble(0.0);
            double regularVol = meta.path("regularMarketVolume").asDouble(0.0);
            String name = meta.path("longName").asText(meta.path("shortName").asText(ticker)).trim();

            List<PricePoint> prices = new ArrayList<>();
            JsonNode timestamps = node.path("timestamp");
            JsonNode closes = node.path("indicators").path("quote").path(0).path("close");

            if (timestamps.isArray() && closes.isArray()) {
                int len = Math.min(timestamps.size(), closes.size());
                for (int i = 0; i < len; i++) {
                    if (closes.get(i) != null && closes.get(i).isNumber()) {
                        double closeVal = closes.get(i).asDouble();
                        if (closeVal > 0) {
                            LocalDate d = Instant.ofEpochSecond(timestamps.get(i).asLong())
                                    .atZone(ZoneOffset.UTC)
                                    .toLocalDate();
                            prices.add(new PricePoint(d.format(MONTH_FMT), scale2(closeVal)));
                        }
                    }
                }
            }

            List<DividendPoint> dividends = new ArrayList<>();
            JsonNode divNode = node.path("events").path("dividends");
            if (divNode.isObject()) {
                List<RawDiv> rawDivs = new ArrayList<>();
                Iterator<Map.Entry<String, JsonNode>> fields = divNode.fields();
                while (fields.hasNext()) {
                    JsonNode item = fields.next().getValue();
                    long ts = item.path("date").asLong(0);
                    double amount = item.path("amount").asDouble(0);
                    if (ts > 0 && amount > 0) {
                        rawDivs.add(new RawDiv(ts, amount));
                    }
                }
                rawDivs.sort(Comparator.comparingLong(RawDiv::ts));
                for (RawDiv rd : rawDivs) {
                    LocalDate d = Instant.ofEpochSecond(rd.ts()).atZone(ZoneOffset.UTC).toLocalDate();
                    dividends.add(new DividendPoint(d.format(DAY_FMT),
                            BigDecimal.valueOf(rd.amount()).setScale(4, RoundingMode.HALF_UP)));
                }
            }

            BigDecimal latestPrice = regularPrice > 0
                    ? scale2(regularPrice)
                    : (prices.isEmpty() ? BigDecimal.ZERO : prices.get(prices.size() - 1).price());
            BigDecimal dailyLiquidity = scale2(regularPrice * regularVol);

            AssetHistory history = new AssetHistory(prices, dividends, latestPrice, dailyLiquidity, cleanName(name, ticker));
            historyCache.put(ticker, new CachedHistory(history, Instant.now()));
            return Optional.of(history);
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private Optional<BrapiSnapshot> fetchBrapi(String ticker) {
        try {
            String url = brapiBaseUrl + "/" + ticker + "?fundamental=true"
                    + (brapiToken == null || brapiToken.isBlank() ? "" : "&token=" + brapiToken);

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("User-Agent", USER_AGENT)
                    .timeout(Duration.ofSeconds(4))
                    .GET()
                    .build();

            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return Optional.empty();
            }

            JsonNode results = objectMapper.readTree(res.body()).path("results");
            if (!results.isArray() || results.isEmpty()) {
                return Optional.empty();
            }

            JsonNode item = results.get(0);
            double price = item.path("regularMarketPrice").asDouble(0.0);
            double eps = item.path("earningsPerShare").asDouble(0.0);
            String longName = item.path("longName").asText(item.path("shortName").asText(ticker));

            return Optional.of(new BrapiSnapshot(price, eps, cleanName(longName, ticker)));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private AssetHistory buildOfflineFallbackHistory(String ticker, double basePrice, double annualDiv) {
        double p = basePrice > 0 ? basePrice : 20.0;
        double[] factors = {0.92, 0.95, 0.93, 0.97, 1.01, 0.99, 1.03, 0.98, 0.96, 1.02, 1.00, 1.00};
        LocalDate now = LocalDate.now().withDayOfMonth(1);
        List<PricePoint> prices = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            LocalDate m = now.minusMonths(11 - i);
            prices.add(new PricePoint(m.format(MONTH_FMT), scale2(p * factors[i])));
        }

        List<DividendPoint> divs = new ArrayList<>();
        if (annualDiv > 0) {
            int payouts = ticker.endsWith("11") && !KNOWN_STOCK_UNITS.contains(ticker) ? 12 : 4;
            BigDecimal each = BigDecimal.valueOf(annualDiv / payouts).setScale(4, RoundingMode.HALF_UP);
            int step = 12 / payouts;
            for (int i = 0; i < payouts; i++) {
                LocalDate d = now.minusMonths(11 - (i * step)).withDayOfMonth(15);
                divs.add(new DividendPoint(d.format(DAY_FMT), each));
            }
        }
        return new AssetHistory(prices, divs, scale2(p), scale2(10_000_000), ticker);
    }

    private AssetType classifyAssetType(String ticker, String name) {
        String upper = (name == null ? "" : name).toUpperCase();
        boolean looksLikeFii = upper.contains("FII") || upper.contains("IMOB") || upper.contains("FUNDO")
                || (ticker.endsWith("11") && !KNOWN_STOCK_UNITS.contains(ticker));
        if (!looksLikeFii) {
            return AssetType.ACAO;
        }
        if (upper.contains("CRI") || upper.contains("RECEB") || upper.contains("RENDA")
                || upper.contains("PAPEL") || upper.contains("KINEA") || upper.contains("CRED")) {
            return AssetType.FII_PAPEL;
        }
        return AssetType.FII_TIJOLO;
    }

    private boolean detectFinancialSector(String ticker, String name) {
        String prefix = ticker.length() >= 4 ? ticker.substring(0, 4) : ticker;
        if (Set.of("BBAS", "ITUB", "BBDC", "SANB", "BPAC", "BRSR", "ABCB", "BMGB", "BBSE", "CXSE", "PSSA", "IRBR").contains(prefix)) {
            return true;
        }
        String upper = (name == null ? "" : name).toUpperCase();
        return upper.contains("BANCO") || upper.contains("SEGUR") || upper.contains("UNIBANCO") || upper.contains("BRADESCO");
    }

    private boolean detectCyclical(String ticker, String name) {
        String prefix = ticker.length() >= 4 ? ticker.substring(0, 4) : ticker;
        if (Set.of("PETR", "VALE", "PRIO", "CSNA", "GGBR", "USIM", "SUZB", "KLBN", "BRKM", "CMIN", "RECV", "BRAV").contains(prefix)) {
            return true;
        }
        String upper = (name == null ? "" : name).toUpperCase();
        return upper.contains("PETRO") || upper.contains("MINER") || upper.contains("SIDER");
    }

    private String inferSectorLabel(AssetType type, boolean financial, boolean cyclical) {
        if (type == AssetType.FII_PAPEL) return "FII Recebiveis";
        if (type == AssetType.FII_TIJOLO) return "FII Tijolo";
        if (financial) return "Financeiro";
        if (cyclical) return "Commodities / Ciclico";
        return "Acoes B3";
    }

    private String cleanName(String raw, String fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        return raw.replaceAll("\\s{2,}", " ").trim();
    }

    public static String normalizeTicker(String raw) {
        if (raw == null) return "";
        String t = raw.trim().toUpperCase();
        if (t.endsWith(".SA")) {
            t = t.substring(0, t.length() - 3);
        }
        return t.replaceAll("[^A-Z0-9]", "");
    }

    private Optional<Quote> findValidCache(String ticker) {
        var rows = jdbc.query(
                "SELECT price, provider, fetched_at FROM quote_cache WHERE ticker = ?",
                (rs, i) -> new CachedQuoteRow(rs.getDouble("price"), rs.getString("provider"), rs.getString("fetched_at")),
                ticker
        );
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        CachedQuoteRow row = rows.get(0);
        if (Duration.between(Instant.parse(row.fetchedAt()), Instant.now()).toMinutes() < cacheMinutes) {
            return Optional.of(new Quote(scale2(row.price()), row.provider() + " (cache)", row.fetchedAt()));
        }
        return Optional.empty();
    }

    private void saveCache(String ticker, BigDecimal price, String provider) {
        jdbc.update(
                """
                INSERT INTO quote_cache (ticker, price, provider, fetched_at)
                VALUES (?, ?, ?, ?)
                ON CONFLICT(ticker) DO UPDATE SET
                    price = excluded.price,
                    provider = excluded.provider,
                    fetched_at = excluded.fetched_at
                """,
                ticker, price.doubleValue(), provider, Instant.now().toString()
        );
    }

    private BigDecimal scale2(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return BigDecimal.ZERO;
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private record CachedQuoteRow(double price, String provider, String fetchedAt) {}
    private record CachedHistory(AssetHistory history, Instant fetchedAt) {}
    private record RawDiv(long ts, double amount) {}
    private record BrapiSnapshot(double price, double eps, String longName) {}
}
