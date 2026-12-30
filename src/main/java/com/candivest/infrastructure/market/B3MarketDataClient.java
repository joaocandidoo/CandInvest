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
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.LinkedHashSet;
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

    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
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

    private static final long FUND_CACHE_MINUTES = 30;
    private static final String BCB_CDI_SGS_URL = "https://api.bcb.gov.br/dados/serie/bcdata.sgs.4389/dados/ultimos/1?formato=json";
    private static final String BCB_SELIC_SGS_URL = "https://api.bcb.gov.br/dados/serie/bcdata.sgs.432/dados/ultimos/1?formato=json";
    private static final String BCB_IPCA_12M_SGS_URL = "https://api.bcb.gov.br/dados/serie/bcdata.sgs.13522/dados/ultimos/1?formato=json";
    private static final String FUNDAMENTUS_STOCKS_TABLE_URL = "https://www.fundamentus.com.br/resultado.php";
    private static final String FUNDAMENTUS_FIIS_TABLE_URL = "https://www.fundamentus.com.br/fii_resultado.php";
    private final String fundamentusUrl;
    private final Map<String, CachedHistory> historyCache = new ConcurrentHashMap<>();
    private final Map<String, CachedFund> fundCache = new ConcurrentHashMap<>();
    private volatile CachedCdi cdiCache;
    private volatile Instant cdiFailureUntil;
    private volatile CachedMacroRates macroRatesCache;
    private volatile Instant macroFailureUntil;

    public B3MarketDataClient(
            ObjectMapper objectMapper,
            JdbcTemplate jdbc,
            @Value("${candivest.market.brapi-base-url:https://brapi.dev/api/quote}") String brapiBaseUrl,
            @Value("${candivest.market.brapi-token:}") String brapiToken,
            @Value("${candivest.market.yahoo-chart-url:https://query1.finance.yahoo.com/v8/finance/chart}") String yahooChartUrl,
            @Value("${candivest.market.fundamentus-url:https://www.fundamentus.com.br/detalhes.php}") String fundamentusUrl,
            @Value("${candivest.market.cache-minutes:15}") long cacheMinutes,
            @Value("${candivest.market.enabled:true}") boolean enabled
    ) {
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
        this.brapiBaseUrl = brapiBaseUrl;
        this.brapiToken = brapiToken;
        this.yahooChartUrl = yahooChartUrl;
        this.fundamentusUrl = fundamentusUrl;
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
            // Brapi (B3) primeiro; Yahoo apenas como fallback secundario da serie de 12 meses.
            Optional<AssetHistory> live = fetchBrapiHistory(cleanTicker);
            if (live.isEmpty() || live.get().prices().isEmpty()) {
                live = fetchYahooHistory(cleanTicker);
            }
            if (live.isPresent() && !live.get().prices().isEmpty()) {
                historyCache.put(cleanTicker, new CachedHistory(live.get(), Instant.now()));
                return live.get();
            }
        }

        return buildOfflineFallbackHistory(cleanTicker, fallbackPrice, fallbackAnnualDividend);
    }

    // Fundamentos ao vivo: Brapi (cotacao/LPA/ROE/dividendos) + Fundamentus (LPA, VPA, ROE, DY, Div.Liq/EBITDA).
    // Yahoo so entra como ultimo recurso (cotacao/dividendos). Dado ausente => campo em missingFields (nunca valor padrao).
    @Override
    public Optional<AssetFundamentals> fetchLiveFundamentals(String ticker) {
        String clean = normalizeTicker(ticker);
        if (!enabled || clean.isBlank()) {
            return Optional.empty();
        }
        CachedFund cf = fundCache.get(clean);
        if (cf != null && Duration.between(cf.fetchedAt(), Instant.now()).toMinutes() < FUND_CACHE_MINUTES) {
            return Optional.of(cf.fundamentals());
        }

        Optional<BrapiSnapshot> brapi = fetchBrapi(clean);
        Optional<FundamentusSnapshot> fnd = fetchFundamentus(clean);
        Optional<AssetHistory> yahoo = Optional.empty();
        List<String> sources = new ArrayList<>();
        brapi.ifPresent(b -> sources.add("Brapi"));
        fnd.ifPresent(f -> sources.add("Fundamentus/B3"));

        double price = brapi.map(BrapiSnapshot::price).filter(p -> p > 0)
                .orElseGet(() -> fnd.map(FundamentusSnapshot::price).filter(p -> p != null && p > 0).orElse(0.0));
        if (price <= 0) {
            yahoo = fetchYahooHistory(clean);
            price = yahoo.map(h -> h.latestPrice().doubleValue()).orElse(0.0);
            if (price > 0) sources.add("Yahoo (cotacao)");
        }
        if (price <= 0) {
            return Optional.empty();
        }

        // Dividendos 12m: Brapi > DY do Fundamentus (inclui 0,0% legitimo) > Yahoo (fallback).
        Double dpa = brapi.map(BrapiSnapshot::dpa12m).orElse(null);
        Double fndDy = fnd.map(FundamentusSnapshot::dy).orElse(null);
        Double volume = brapi.map(BrapiSnapshot::volume).orElse(null);
        Double fndLiquidity = fnd.map(FundamentusSnapshot::liquidity).orElse(null);
        if ((dpa == null && fndDy == null) || (volume == null && fndLiquidity == null)) {
            if (yahoo.isEmpty()) yahoo = fetchYahooHistory(clean);
        }
        if (dpa == null && yahoo.isPresent() && !yahoo.get().dividends().isEmpty()) {
            dpa = yahoo.get().dividends().stream().mapToDouble(d -> d.amount().doubleValue()).sum();
            if (!sources.contains("Yahoo (dividendos)")) sources.add("Yahoo (dividendos)");
        }
        if (dpa == null && fndDy != null) {
            dpa = Math.max(0.0, fndDy * price);
        }

        Double eps = brapi.map(BrapiSnapshot::eps).orElse(null);
        if (eps == null) eps = fnd.map(FundamentusSnapshot::lpa).orElse(null);
        Double vpa = brapi.map(BrapiSnapshot::bookValue).orElse(null);
        if (vpa == null) vpa = fnd.map(FundamentusSnapshot::vpa).orElse(null);
        Double roe = brapi.map(BrapiSnapshot::roe).orElse(null);
        if (roe == null) roe = fnd.map(FundamentusSnapshot::roe).orElse(null);
        Double divEbitda = fnd.map(FundamentusSnapshot::divEbitda).orElse(null);
        if (divEbitda == null) divEbitda = brapi.map(BrapiSnapshot::divEbitda).orElse(null);
        // Se LPA <= 0 (prejuizo), payout nao e aplicavel (0.0), nao uma falha de API.
        Double payout = (dpa != null && eps != null)
                ? (eps > 0 ? dpa / eps : 0.0)
                : null;
        double currentRatio = fnd.map(FundamentusSnapshot::currentRatio).orElse(null) == null
                ? 0.0 : fnd.get().currentRatio();
        double liquidity = fndLiquidity != null && fndLiquidity > 0
                ? fndLiquidity
                : (volume != null ? volume * price : yahoo.map(h -> h.dailyLiquidity().doubleValue()).orElse(0.0));

        Set<String> missing = new LinkedHashSet<>();
        if (eps == null) missing.add(AssetFundamentals.LPA);
        if (vpa == null) missing.add(AssetFundamentals.VPA);
        if (roe == null) missing.add(AssetFundamentals.ROE);
        if (payout == null) missing.add(AssetFundamentals.PAYOUT);
        if (divEbitda == null) missing.add(AssetFundamentals.DIV_LIQ_EBITDA);
        if (dpa == null) missing.add(AssetFundamentals.DIVIDENDOS);

        final Optional<AssetHistory> yahooFinal = yahoo;
        String name = brapi.map(BrapiSnapshot::longName).filter(s -> s != null && !s.isBlank())
                .orElseGet(() -> fnd.map(FundamentusSnapshot::companyName).filter(s -> s != null && !s.isBlank())
                        .orElseGet(() -> yahooFinal.map(AssetHistory::displayName).orElse(clean)));
        AssetType type = classifyAssetType(clean, name);
        boolean isFinancial = detectFinancialSector(clean, name);
        boolean isCyclical = detectCyclical(clean, name);
        String sector = fnd.map(FundamentusSnapshot::sector).filter(s -> s != null && !s.isBlank())
                .orElseGet(() -> inferSectorLabel(type, isFinancial, isCyclical));

        double dpaV = dpa == null ? 0.0 : dpa;
        String catalysts = type.isFii()
                ? "Renda recorrente isenta para PF na B3; acompanhe relatorio gerencial mensal e indexadores da carteira."
                : "Ativo consultado ao vivo na B3; confira calendario de resultados e distribuicao de proventos.";
        String risks = isCyclical
                ? "Empresa ciclica (regra Peter Lynch): evite decidir apenas por P/L ou dividendo de pico de ciclo."
                : "Campos nao informados pela fonte ficam INCONCLUSIVOS (0 pontos) e bloqueiam o selo COMPRAR.";

        AssetFundamentals f = new AssetFundamentals(
                clean, name, type, sector, isFinancial, isCyclical, true,
                price,
                vpa == null ? 0.0 : vpa,
                eps == null ? 0.0 : eps,
                dpaV,
                dpa == null ? 0.0 : dpaV / price,
                roe == null ? 0.0 : roe,
                0.0,
                divEbitda == null ? 0.0 : divEbitda,
                currentRatio,
                payout == null ? 0.0 : payout,
                false, false, false, false,
                0, 0.0,
                liquidity,
                0.0, 0.0, 0.10,
                catalysts, risks,
                String.join(" + ", sources),
                LocalDate.now().toString(),
                missing
        );
        fundCache.put(clean, new CachedFund(f, Instant.now()));
        return Optional.of(f);
    }

    private Optional<FundamentusSnapshot> fetchFundamentus(String ticker) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(fundamentusUrl + "?papel=" + ticker))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "pt-BR,pt;q=0.9")
                    .header("Referer", "https://www.fundamentus.com.br/")
                    .timeout(Duration.ofSeconds(8))
                    .GET()
                    .build();
            HttpResponse<byte[]> res = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (res.statusCode() != 200) {
                return Optional.empty();
            }
            String html = new String(res.body(), StandardCharsets.ISO_8859_1)
                    .replaceAll("(?s)<script.*?</script>|<style.*?</style>", " ")
                    .replaceAll("<[^>]*>", "|");
            List<String> tokens = new ArrayList<>();
            for (String s : html.split("\\|")) {
                String t = s.replace("&nbsp;", " ").trim();
                if (!t.isEmpty()) tokens.add(t);
            }
            Double price = fundValue(tokens, "cotacao");
            Double lpa = fundValue(tokens, "lpa");
            Double vpa = fundValue(tokens, "vpa", "vpcota");
            Double roe = fundValue(tokens, "roe");
            Double dy = fundValue(tokens, "divyield");
            Double dle = fundValue(tokens, "divliqebitda", "dliqebitda");
            if (dle == null) {
                Double dividaLiquida = fundValue(tokens, "divliquida", "dividaliquida", "divliq");
                Double valorDaFirma = fundValue(tokens, "valordafirma", "valorfirma");
                Double evEbitda = fundValue(tokens, "evebitda");
                dle = computeDivLiqEbitda(dividaLiquida, valorDaFirma, evEbitda);
                if (dle == null) {
                    Double pEbit = fundValue(tokens, "pebit");
                    Double evEbit = fundValue(tokens, "evebit");
                    dle = computeDivLiqEbitdaFromRatios(pEbit, evEbit, evEbitda);
                }
            }
            Double cr = fundValue(tokens, "liquidezcorr");
            Double liq = fundValue(tokens, "volmed2m");
            String companyName = fundText(tokens, "empresa", "nome");
            String sector = fundText(tokens, "setor", "segmento");
            if (price == null && lpa == null && vpa == null && roe == null && dy == null && dle == null) {
                return Optional.empty();
            }
            return Optional.of(new FundamentusSnapshot(price, lpa, vpa, roe, dy, dle, cr, liq, companyName, sector));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    // Identidade exata: Div.Liq/EBITDA = (EV/EBITDA) * (1 - (P/EBIT)/(EV/EBIT)) quando EV/EBIT > 0 e EV/EBITDA > 0.
    public static Double computeDivLiqEbitdaFromRatios(Double pEbit, Double evEbit, Double evEbitda) {
        if (pEbit == null || evEbit == null || evEbitda == null) {
            return null;
        }
        if (pEbit <= 0.0 || evEbit <= 0.0 || evEbitda <= 0.0) {
            return null;
        }
        return evEbitda * (1.0 - (pEbit / evEbit));
    }

    private static String fundText(List<String> tokens, String... labels) {
        Set<String> wanted = Set.of(labels);
        for (int i = 0; i < tokens.size() - 1; i++) {
            if (wanted.contains(normalizeLabel(tokens.get(i)))) {
                String v = tokens.get(i + 1).trim();
                if (!v.isEmpty() && !v.equals("-") && !v.equals("?")) {
                    return v;
                }
            }
        }
        return null;
    }

    // Calcula Div. Liq./EBITDA a partir de Div. Liquida, Valor da firma (EV) e EV/EBITDA.
    // Divida liquida negativa (caixa liquido) gera indice negativo valido; EBITDA <= 0 (EV/EBITDA <= 0) retorna null.
    static Double computeDivLiqEbitda(Double dividaLiquida, Double valorDaFirma, Double evEbitda) {
        if (dividaLiquida == null || valorDaFirma == null || evEbitda == null) {
            return null;
        }
        if (valorDaFirma <= 0.0 || evEbitda <= 0.0) {
            return null;
        }
        return (dividaLiquida / valorDaFirma) * evEbitda;
    }

    // Procura o rotulo (normalizado, sem acento/pontuacao) e devolve o proximo token numerico (percentuais viram fracao).
    private static Double fundValue(List<String> tokens, String... labels) {
        Set<String> wanted = Set.of(labels);
        for (int i = 0; i < tokens.size() - 1; i++) {
            if (wanted.contains(normalizeLabel(tokens.get(i)))) {
                return parseBrNumber(tokens.get(i + 1));
            }
        }
        return null;
    }

    private static String normalizeLabel(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase().replaceAll("[^a-z0-9]", "");
    }

    private static Double parseBrNumber(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        boolean pct = s.endsWith("%");
        s = s.replace("%", "").replace(".", "").replace(",", ".").trim();
        if (s.isEmpty() || s.equals("-")) return null;
        try {
            double v = Double.parseDouble(s);
            return pct ? v / 100.0 : v;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private Optional<AssetHistory> fetchYahooHistory(String ticker) {
        Optional<AssetHistory> r = fetchYahooFrom(yahooChartUrl, ticker);
        return r.isPresent() ? r : fetchYahooFrom(yahooChartUrl.replace("query1", "query2"), ticker);
    }

    private Optional<AssetHistory> fetchYahooFrom(String baseUrl, String ticker) {
        try {
            String symbol = ticker.endsWith(".SA") ? ticker : ticker + ".SA";
            String url = baseUrl + "/" + symbol + "?range=1y&interval=1mo&events=div";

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

    private Optional<JsonNode> brapiItem(String ticker, String query) {
        try {
            String url = brapiBaseUrl + "/" + ticker + "?" + query
                    + (brapiToken == null || brapiToken.isBlank() ? "" : "&token=" + brapiToken);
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
            JsonNode results = objectMapper.readTree(res.body()).path("results");
            return results.isArray() && !results.isEmpty() ? Optional.of(results.get(0)) : Optional.empty();
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private static Double num(JsonNode n, String field) {
        JsonNode v = n == null ? null : n.get(field);
        return v != null && v.isNumber() ? v.asDouble() : null;
    }

    private Optional<BrapiSnapshot> fetchBrapi(String ticker) {
        Optional<JsonNode> main = brapiItem(ticker, "fundamental=true&dividends=true");
        if (main.isEmpty()) {
            return Optional.empty();
        }
        JsonNode item = main.get();
        Double roe = null;
        Double bookValue = null;
        Double divEbitda = null;
        Optional<JsonNode> mod = brapiItem(ticker, "modules=financialData,defaultKeyStatistics");
        if (mod.isPresent()) {
            JsonNode fin = mod.get().path("financialData");
            roe = num(fin, "returnOnEquity");
            bookValue = num(mod.get().path("defaultKeyStatistics"), "bookValue");
            Double totalDebt = num(fin, "totalDebt");
            Double totalCash = num(fin, "totalCash");
            Double ebitda = num(fin, "ebitda");
            if (totalDebt != null && totalCash != null && ebitda != null && ebitda > 0.0) {
                divEbitda = (totalDebt - totalCash) / ebitda;
            }
        }
        List<DividendPoint> divs = parseBrapiDividends(item);
        Double dpa = divs.isEmpty() ? null : divs.stream().mapToDouble(d -> d.amount().doubleValue()).sum();
        double price = item.path("regularMarketPrice").asDouble(0.0);
        String longName = item.path("longName").asText(item.path("shortName").asText(ticker));
        return Optional.of(new BrapiSnapshot(price, num(item, "earningsPerShare"), cleanName(longName, ticker),
                roe, bookValue, dpa, num(item, "regularMarketVolume"), divEbitda));
    }

    // Proventos em dinheiro dos ultimos 12 meses (Brapi dividendsData.cashDividends).
    private List<DividendPoint> parseBrapiDividends(JsonNode item) {
        List<DividendPoint> out = new ArrayList<>();
        JsonNode arr = item.path("dividendsData").path("cashDividends");
        if (!arr.isArray()) return out;
        LocalDate limit = LocalDate.now().minusMonths(12);
        List<RawDiv> raw = new ArrayList<>();
        for (JsonNode d : arr) {
            String date = d.path("paymentDate").asText(d.path("lastDatePrior").asText(""));
            double rate = d.path("rate").asDouble(0.0);
            if (date.length() < 10 || rate <= 0) continue;
            try {
                LocalDate ld = LocalDate.parse(date.substring(0, 10));
                if (ld.isBefore(limit) || ld.isAfter(LocalDate.now().plusDays(1))) continue;
                raw.add(new RawDiv(ld.atStartOfDay().toEpochSecond(ZoneOffset.UTC), rate));
            } catch (Exception ignored) {
                // data invalida: ignora o provento
            }
        }
        raw.sort(Comparator.comparingLong(RawDiv::ts));
        for (RawDiv r : raw) {
            out.add(new DividendPoint(Instant.ofEpochSecond(r.ts()).atZone(ZoneOffset.UTC).toLocalDate().format(DAY_FMT),
                    BigDecimal.valueOf(r.amount()).setScale(4, RoundingMode.HALF_UP)));
        }
        return out;
    }

    // Serie de 12 meses via Brapi (fonte principal B3).
    private Optional<AssetHistory> fetchBrapiHistory(String ticker) {
        Optional<JsonNode> opt = brapiItem(ticker, "range=1y&interval=1mo&dividends=true");
        if (opt.isEmpty()) return Optional.empty();
        JsonNode item = opt.get();
        List<PricePoint> prices = new ArrayList<>();
        for (JsonNode p : item.path("historicalDataPrice")) {
            double close = p.path("close").asDouble(0.0);
            long ts = p.path("date").asLong(0);
            if (close > 0 && ts > 0) {
                prices.add(new PricePoint(Instant.ofEpochSecond(ts).atZone(ZoneOffset.UTC).toLocalDate().format(MONTH_FMT),
                        scale2(close)));
            }
        }
        if (prices.size() < 6) return Optional.empty();
        double reg = item.path("regularMarketPrice").asDouble(0.0);
        BigDecimal latest = reg > 0 ? scale2(reg) : prices.get(prices.size() - 1).price();
        BigDecimal liq = scale2(reg * item.path("regularMarketVolume").asDouble(0.0));
        String name = cleanName(item.path("longName").asText(item.path("shortName").asText(ticker)), ticker);
        return Optional.of(new AssetHistory(prices, parseBrapiDividends(item), latest, liq, name));
    }

    private AssetHistory buildOfflineFallbackHistory(String ticker, double basePrice, double annualDiv) {
        // Ultimo recurso (todas as fontes fora do ar): serie plana na ultima cotacao conhecida, sem oscilacao inventada.
        double p = basePrice > 0 ? basePrice : 0.0;
        LocalDate now = LocalDate.now().withDayOfMonth(1);
        List<PricePoint> prices = new ArrayList<>();
        if (p > 0) {
            for (int i = 0; i < 12; i++) {
                LocalDate m = now.minusMonths(11 - i);
                prices.add(new PricePoint(m.format(MONTH_FMT), scale2(p)));
            }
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
        return new AssetHistory(prices, divs, scale2(p), BigDecimal.ZERO, ticker);
    }


    public static AssetType classifyAssetType(String ticker, String name) {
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

    public static boolean detectFinancialSector(String ticker, String name) {
        String prefix = ticker.length() >= 4 ? ticker.substring(0, 4) : ticker;
        if (Set.of("BBAS", "ITUB", "BBDC", "SANB", "BPAC", "BRSR", "ABCB", "BMGB", "BBSE", "CXSE", "PSSA", "IRBR").contains(prefix)) {
            return true;
        }
        String upper = (name == null ? "" : name).toUpperCase();
        return upper.contains("BANCO") || upper.contains("SEGUR") || upper.contains("UNIBANCO") || upper.contains("BRADESCO");
    }

    public static boolean detectCyclical(String ticker, String name) {
        String prefix = ticker.length() >= 4 ? ticker.substring(0, 4) : ticker;
        if (Set.of("PETR", "VALE", "PRIO", "CSNA", "GGBR", "USIM", "SUZB", "KLBN", "BRKM", "CMIN", "RECV", "BRAV").contains(prefix)) {
            return true;
        }
        String upper = (name == null ? "" : name).toUpperCase();
        return upper.contains("PETRO") || upper.contains("MINER") || upper.contains("SIDER");
    }

    public static String inferSectorLabel(AssetType type, boolean financial, boolean cyclical) {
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
        t = t.replaceAll("[^A-Z0-9]", "");
        if (t.matches("^[A-Z]{4}[3456]F$")) {
            t = t.substring(0, t.length() - 1);
        }
        return t;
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

    @Override
    public Optional<Double> getOfficialCdiPct() {
        if (!enabled) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now();
        CachedCdi cached = this.cdiCache;
        if (cached != null && today.equals(cached.date())) {
            return Optional.of(cached.cdiPct());
        }
        Instant retryAfter = this.cdiFailureUntil;
        if (retryAfter != null && Instant.now().isBefore(retryAfter)) {
            return Optional.empty();
        }

        Optional<Double> cdi = fetchBcbSgsLastValue(BCB_CDI_SGS_URL)
                .filter(v -> v > 0.0 && v < 100.0);
        if (cdi.isEmpty()) {
            cdi = fetchBcbSgsLastValue(BCB_SELIC_SGS_URL)
                    .filter(v -> v > 0.10 && v < 100.0)
                    .map(v -> v - 0.10);
        }
        if (cdi.isPresent()) {
            this.cdiCache = new CachedCdi(cdi.get(), today);
            this.cdiFailureUntil = null;
            return cdi;
        }
        this.cdiFailureUntil = Instant.now().plus(Duration.ofMinutes(15));
        return Optional.empty();
    }

    private Optional<Double> fetchBcbSgsLastValue(String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(3))
                    .GET()
                    .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return Optional.empty();
            }
            JsonNode arr = objectMapper.readTree(res.body());
            if (!arr.isArray() || arr.isEmpty()) {
                return Optional.empty();
            }
            String raw = arr.get(0).path("valor").asText("").trim().replace(",", ".");
            if (raw.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(Double.parseDouble(raw));
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    @Override
    public boolean isMarketEnabled() {
        return enabled;
    }

    @Override
    public Optional<MacroRates> getOfficialMacroRates() {
        if (!enabled) {
            return Optional.empty();
        }
        LocalDate today = LocalDate.now();
        CachedMacroRates cached = this.macroRatesCache;
        if (cached != null && today.equals(cached.date())) {
            return Optional.of(cached.rates());
        }
        Instant retryAfter = this.macroFailureUntil;
        if (retryAfter != null && Instant.now().isBefore(retryAfter)) {
            return Optional.empty();
        }
        Optional<Double> selicOpt = fetchBcbSgsLastValue(BCB_SELIC_SGS_URL).filter(v -> v > 0.0 && v < 100.0);
        Optional<Double> cdiOpt = fetchBcbSgsLastValue(BCB_CDI_SGS_URL).filter(v -> v > 0.0 && v < 100.0);
        Optional<Double> ipcaOpt = fetchBcbSgsLastValue(BCB_IPCA_12M_SGS_URL).filter(v -> v > -20.0 && v < 100.0);
        if (selicOpt.isEmpty() && cdiOpt.isEmpty() && ipcaOpt.isEmpty()) {
            this.macroFailureUntil = Instant.now().plus(Duration.ofMinutes(15));
            return Optional.empty();
        }
        double selic = selicOpt.orElseGet(() -> cdiOpt.map(c -> c + 0.10).orElse(13.75));
        double cdi = cdiOpt.orElseGet(() -> Math.max(0.0, selic - 0.10));
        double ipca = ipcaOpt.orElse(4.82);
        MacroRates rates = new MacroRates(selic, cdi, ipca);
        this.macroRatesCache = new CachedMacroRates(rates, today);
        this.cdiCache = new CachedCdi(cdi, today);
        this.macroFailureUntil = null;
        return Optional.of(rates);
    }

    @Override
    public List<FundamentusStockRow> fetchFundamentusStocksTable() {
        if (!enabled) return List.of();
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(FUNDAMENTUS_STOCKS_TABLE_URL))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "pt-BR,pt;q=0.9")
                    .header("Referer", "https://www.fundamentus.com.br/")
                    .timeout(Duration.ofSeconds(12))
                    .GET()
                    .build();
            HttpResponse<byte[]> res = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (res.statusCode() != 200) return List.of();
            String html = new String(res.body(), StandardCharsets.ISO_8859_1);
            return parseFundamentusStocksHtml(html);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public static List<FundamentusStockRow> parseFundamentusStocksHtml(String html) {
        List<FundamentusStockRow> rows = new ArrayList<>();
        if (html == null || html.isBlank()) return rows;
        int tbodyStart = html.indexOf("<tbody");
        int tbodyEnd = tbodyStart >= 0 ? html.indexOf("</tbody>", tbodyStart) : -1;
        String body = (tbodyStart >= 0 && tbodyEnd > tbodyStart) ? html.substring(tbodyStart, tbodyEnd) : html;
        String[] trs = body.split("(?i)<tr[^>]*>");
        for (String tr : trs) {
            if (!tr.contains("<td")) continue;
            List<String> cols = extractTableCells(tr);
            if (cols.size() < 21) continue;
            String ticker = normalizeTicker(cols.get(0));
            if (ticker.isBlank() || !ticker.matches("^[A-Z]{4}\\d{1,2}$")) continue;
            Double price = parseBrNumber(cols.get(1));
            if (price == null || price <= 0.0) continue;
            Double pl = parseBrNumber(cols.get(2));
            Double pvp = parseBrNumber(cols.get(3));
            Double dy = parseBrNumber(cols.get(5));
            Double pEbit = parseBrNumber(cols.get(8));
            Double evEbit = parseBrNumber(cols.get(10));
            Double evEbitda = parseBrNumber(cols.get(11));
            // Fundamentus resultado.php tem 22 colunas (Mrg Bruta/EBIT/Liq em 12..14, Liq.Corr em 15, ROIC 16, ROE 17, Liq.2m 18, Patrim 19, DivBrut/Patrim 20).
            int offset = cols.size() >= 22 ? 1 : 0;
            Double liqCorr = parseBrNumber(cols.get(14 + offset));
            Double roe = parseBrNumber(cols.get(16 + offset));
            Double liq2m = parseBrNumber(cols.get(17 + offset));
            Double divBrutPatrim = parseBrNumber(cols.get(19 + offset));
            rows.add(new FundamentusStockRow(
                    ticker, price, pl, pvp, dy, pEbit, evEbit, evEbitda,
                    liqCorr, roe, liq2m == null ? 0.0 : liq2m, divBrutPatrim
            ));
        }
        return rows;
    }

    @Override
    public List<FundamentusFiiRow> fetchFundamentusFiisTable() {
        if (!enabled) return List.of();
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(FUNDAMENTUS_FIIS_TABLE_URL))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                    .header("Accept-Language", "pt-BR,pt;q=0.9")
                    .header("Referer", "https://www.fundamentus.com.br/")
                    .timeout(Duration.ofSeconds(12))
                    .GET()
                    .build();
            HttpResponse<byte[]> res = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
            if (res.statusCode() != 200) return List.of();
            String html = new String(res.body(), StandardCharsets.ISO_8859_1);
            return parseFundamentusFiisHtml(html);
        } catch (Exception ignored) {
            return List.of();
        }
    }

    public static List<FundamentusFiiRow> parseFundamentusFiisHtml(String html) {
        List<FundamentusFiiRow> rows = new ArrayList<>();
        if (html == null || html.isBlank()) return rows;
        int tbodyStart = html.indexOf("<tbody");
        int tbodyEnd = tbodyStart >= 0 ? html.indexOf("</tbody>", tbodyStart) : -1;
        String body = (tbodyStart >= 0 && tbodyEnd > tbodyStart) ? html.substring(tbodyStart, tbodyEnd) : html;
        String[] trs = body.split("(?i)<tr[^>]*>");
        for (String tr : trs) {
            if (!tr.contains("<td")) continue;
            List<String> cols = extractTableCells(tr);
            if (cols.size() < 8) continue;
            String ticker = normalizeTicker(cols.get(0));
            if (ticker.isBlank() || !ticker.matches("^[A-Z]{4}11B?$")) continue;
            String segment = cols.get(1).trim();
            Double price = parseBrNumber(cols.get(2));
            if (price == null || price <= 0.0) continue;
            Double ffoYield = parseBrNumber(cols.get(3));
            Double dy = parseBrNumber(cols.get(4));
            Double pvp = parseBrNumber(cols.get(5));
            Double liq = parseBrNumber(cols.get(7));
            Double vacancy = cols.size() > 12 ? parseBrNumber(cols.get(12)) : null;
            rows.add(new FundamentusFiiRow(
                    ticker, segment.isBlank() ? "FII" : segment, price, ffoYield, dy, pvp,
                    liq == null ? 0.0 : liq, vacancy
            ));
        }
        return rows;
    }

    private static List<String> extractTableCells(String trHtml) {
        List<String> cells = new ArrayList<>();
        String[] parts = trHtml.split("(?i)<td[^>]*>");
        for (int i = 1; i < parts.length; i++) {
            String cell = parts[i];
            int end = cell.toLowerCase().indexOf("</td>");
            if (end >= 0) cell = cell.substring(0, end);
            String clean = cell.replaceAll("<[^>]*>", " ")
                    .replace("&nbsp;", " ")
                    .replace("&amp;", "&")
                    .replaceAll("\\s+", " ")
                    .trim();
            cells.add(clean);
        }
        return cells;
    }

    @Override
    public List<BrapiListRow> fetchBrapiQuoteList(String type) {
        if (!enabled) return List.of();
        try {
            String url = brapiBaseUrl + "/list?sortBy=volume&sortOrder=desc&limit=500"
                    + (type != null && !type.isBlank() ? "&type=" + type : "")
                    + (brapiToken == null || brapiToken.isBlank() ? "" : "&token=" + brapiToken);
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(10))
                    .GET()
                    .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) return List.of();
            JsonNode stocks = objectMapper.readTree(res.body()).path("stocks");
            if (!stocks.isArray()) return List.of();
            List<BrapiListRow> out = new ArrayList<>();
            for (JsonNode s : stocks) {
                String ticker = normalizeTicker(s.path("stock").asText(""));
                double close = s.path("close").asDouble(0.0);
                if (ticker.isBlank() || close <= 0.0) continue;
                String name = cleanName(s.path("name").asText(ticker), ticker);
                double vol = s.path("volume").asDouble(0.0);
                String sector = s.path("sector").asText("").trim();
                String itemType = s.path("type").asText(type == null ? "" : type).trim();
                out.add(new BrapiListRow(ticker, name, close, vol, sector, itemType));
            }
            return out;
        } catch (Exception ignored) {
            return List.of();
        }
    }

    private BigDecimal scale2(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return BigDecimal.ZERO;
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private record CachedQuoteRow(double price, String provider, String fetchedAt) {}
    private record CachedHistory(AssetHistory history, Instant fetchedAt) {}
    private record RawDiv(long ts, double amount) {}
    private record BrapiSnapshot(double price, Double eps, String longName, Double roe, Double bookValue,
                                 Double dpa12m, Double volume, Double divEbitda) {}
    private record FundamentusSnapshot(Double price, Double lpa, Double vpa, Double roe, Double dy,
                                       Double divEbitda, Double currentRatio, Double liquidity,
                                       String companyName, String sector) {}
    private record CachedFund(AssetFundamentals fundamentals, Instant fetchedAt) {}
    private record CachedCdi(double cdiPct, LocalDate date) {}
    private record CachedMacroRates(MacroRates rates, LocalDate date) {}
}
