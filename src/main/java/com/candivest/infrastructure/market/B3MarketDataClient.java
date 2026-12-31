package com.candivest.infrastructure.market;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.DividendPoint;
import com.candivest.domain.model.HistoryPeriod;
import com.candivest.domain.model.PricePoint;
import com.candivest.infrastructure.persistence.MarketHistoryRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.LinkedHashMap;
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
import java.util.Locale;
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
    private final MarketHistoryRepository historyRepository;
    private final String brapiBaseUrl;
    private final String brapiToken;
    private final String yahooChartUrl;
    private final String globalApiUrl;
    private final String globalApiKey;
    private final long cacheMinutes;
    private final boolean enabled;

    private static final long FUND_CACHE_MINUTES = 30;
    private static final long HISTORY_CACHE_HOURS = 12;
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

    @Autowired
    public B3MarketDataClient(
            ObjectMapper objectMapper,
            JdbcTemplate jdbc,
            MarketHistoryRepository historyRepository,
            @Value("${candivest.market.brapi-base-url:https://brapi.dev/api/quote}") String brapiBaseUrl,
            @Value("${candivest.market.brapi-token:}") String brapiToken,
            @Value("${candivest.market.yahoo-chart-url:https://query1.finance.yahoo.com/v8/finance/chart}") String yahooChartUrl,
            @Value("${candivest.market.fundamentus-url:https://www.fundamentus.com.br/detalhes.php}") String fundamentusUrl,
            @Value("${candivest.market.global-api-url:}") String globalApiUrl,
            @Value("${candivest.market.global-api-key:}") String globalApiKey,
            @Value("${candivest.market.cache-minutes:15}") long cacheMinutes,
            @Value("${candivest.market.enabled:true}") boolean enabled
    ) {
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
        this.objectMapper = objectMapper;
        this.jdbc = jdbc;
        this.historyRepository = historyRepository;
        this.brapiBaseUrl = brapiBaseUrl;
        this.brapiToken = brapiToken;
        this.yahooChartUrl = yahooChartUrl;
        this.fundamentusUrl = fundamentusUrl;
        this.globalApiUrl = globalApiUrl == null ? "" : globalApiUrl.trim();
        this.globalApiKey = globalApiKey == null ? "" : globalApiKey.trim();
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
        boolean isGlobal = isGlobalTicker(cleanTicker);
        if (enabled) {
            if (!isGlobal) {
                Optional<BrapiSnapshot> brapi = fetchBrapi(cleanTicker);
                if (brapi.isPresent() && brapi.get().price() > 0) {
                    BigDecimal price = scale2(brapi.get().price());
                    saveCache(cleanTicker, price, "brapi.dev");
                    return new Quote(price, "brapi.dev", nowIso);
                }
            } else {
                Optional<Double> globalApiPrice = fetchGlobalApiPrice(cleanTicker);
                if (globalApiPrice.isPresent() && globalApiPrice.get() > 0) {
                    BigDecimal price = scale2(globalApiPrice.get());
                    saveCache(cleanTicker, price, "Global API");
                    return new Quote(price, "Global API", nowIso);
                }
            }

            Optional<AssetHistory> yahoo = fetchYahooHistory(cleanTicker, "1mo", "1d");
            if (yahoo.isPresent() && yahoo.get().latestPrice().compareTo(BigDecimal.ZERO) > 0) {
                BigDecimal price = yahoo.get().latestPrice();
                String provider = isGlobal ? "Yahoo Global" : "Yahoo B3";
                saveCache(cleanTicker, price, provider);
                return new Quote(price, provider, nowIso);
            }
        }

        BigDecimal fallback = scale2(fallbackReferencePrice);
        if (fallback.compareTo(BigDecimal.ZERO) > 0) {
            String provider = isGlobal ? "Global Universe (snapshot)" : "Bigdata.com (snapshot)";
            saveCache(cleanTicker, fallback, provider);
        }
        return new Quote(fallback, isGlobal ? "Global Universe (snapshot)" : "Bigdata.com (snapshot)", nowIso);
    }

    @Override
    public AssetHistory getHistory(String ticker, double fallbackPrice, double fallbackAnnualDividend) {
        return getHistory(ticker, "1A", fallbackPrice, fallbackAnnualDividend);
    }

    @Override
    public AssetHistory getHistory(String ticker, String periodo, double fallbackPrice, double fallbackAnnualDividend) {
        String cleanTicker = normalizeTicker(ticker);
        HistoryPeriod hp = HistoryPeriod.parse(periodo);
        LocalDate fromDate = hp.startDate(LocalDate.now());

        // 1. Garante cache no SQLite (5 anos por padrao; 10 anos / max quando solicitado).
        ensureExtendedHistoryCached(cleanTicker, hp, fallbackPrice, fallbackAnnualDividend);

        List<PricePoint> prices = historyRepository.findPrices(cleanTicker, fromDate);
        List<DividendPoint> divs = historyRepository.findDividends(cleanTicker, fromDate);

        if (prices.isEmpty() && hp != HistoryPeriod.MAX) {
            prices = historyRepository.findPrices(cleanTicker, LocalDate.of(1990, 1, 1));
        }

        BigDecimal latestPrice = prices.isEmpty()
                ? scale2(fallbackPrice)
                : prices.get(prices.size() - 1).price();
        CachedHistory cached = historyCache.get(cleanTicker);
        BigDecimal liq = cached != null ? cached.history().dailyLiquidity() : BigDecimal.ZERO;
        String displayName = cached != null ? cached.history().displayName() : cleanTicker;
        return new AssetHistory(prices, divs, latestPrice, liq, displayName);
    }

    private void ensureExtendedHistoryCached(String cleanTicker, HistoryPeriod hp, double fallbackPrice, double fallbackAnnualDividend) {
        boolean needsLongHistory = hp == HistoryPeriod.A10 || hp == HistoryPeriod.MAX;
        Optional<Instant> lastFetched = historyRepository.findLastFetchedAt(cleanTicker);
        int existingCount = historyRepository.countPrices(cleanTicker);
        boolean hasLongHistory = !needsLongHistory || historyRepository.findOldestPriceDate(cleanTicker)
                .map(d -> !d.isAfter(LocalDate.now().minusYears(6)))
                .orElse(false);
        if (lastFetched.isPresent()
                && existingCount >= 20
                && hasLongHistory
                && Duration.between(lastFetched.get(), Instant.now()).toHours() < HISTORY_CACHE_HOURS) {
            return;
        }

        boolean isGlobal = isGlobalTicker(cleanTicker);
        String moeda = isGlobal ? "USD" : "BRL";
        String yahooRange = hp == HistoryPeriod.MAX ? "max" : (hp == HistoryPeriod.A10 ? "10y" : "5y");

        if (enabled) {
            Optional<AssetHistory> weeklyLong = fetchYahooHistory(cleanTicker, yahooRange, "1wk");
            if ((weeklyLong.isEmpty() || weeklyLong.get().prices().isEmpty()) && hp == HistoryPeriod.MAX) {
                weeklyLong = fetchYahooHistory(cleanTicker, "max", "1mo");
            }
            if ((weeklyLong.isEmpty() || weeklyLong.get().prices().isEmpty()) && needsLongHistory) {
                weeklyLong = fetchYahooHistory(cleanTicker, "10y", "1wk");
            }
            if (weeklyLong.isEmpty() || weeklyLong.get().prices().isEmpty()) {
                weeklyLong = fetchYahooHistory(cleanTicker, "5y", "1wk");
            }
            Optional<AssetHistory> daily1m = fetchYahooHistory(cleanTicker, "1mo", "1d");
            List<PricePoint> mergedPrices = new ArrayList<>();
            List<DividendPoint> mergedDivs = new ArrayList<>();
            BigDecimal latest = scale2(fallbackPrice);
            BigDecimal liq = BigDecimal.ZERO;
            String displayName = cleanTicker;
            String provider = (isGlobal ? "Yahoo Global " : "Yahoo B3 ") + yahooRange;

            if (weeklyLong.isPresent() && !weeklyLong.get().prices().isEmpty()) {
                mergedPrices.addAll(weeklyLong.get().prices());
                mergedDivs.addAll(weeklyLong.get().dividends());
                latest = weeklyLong.get().latestPrice();
                liq = weeklyLong.get().dailyLiquidity();
                displayName = weeklyLong.get().displayName();
            }
            if (daily1m.isPresent() && !daily1m.get().prices().isEmpty()) {
                mergedPrices.addAll(daily1m.get().prices());
                mergedDivs.addAll(daily1m.get().dividends());
                if (daily1m.get().latestPrice().signum() > 0) latest = daily1m.get().latestPrice();
                if (daily1m.get().dailyLiquidity().signum() > 0) liq = daily1m.get().dailyLiquidity();
            }

            if (mergedPrices.size() < 20 && !isGlobal) {
                Optional<AssetHistory> brapi5y = fetchBrapiHistory5y(cleanTicker);
                if (brapi5y.isPresent() && brapi5y.get().prices().size() > mergedPrices.size()) {
                    mergedPrices = brapi5y.get().prices();
                    mergedDivs = brapi5y.get().dividends();
                    latest = brapi5y.get().latestPrice();
                    liq = brapi5y.get().dailyLiquidity();
                    displayName = brapi5y.get().displayName();
                    provider = "Brapi B3 5y";
                }
            }

            if (!mergedPrices.isEmpty()) {
                historyRepository.upsertPrices(cleanTicker, moeda, provider, mergedPrices);
                if (!mergedDivs.isEmpty()) {
                    historyRepository.upsertDividends(cleanTicker, moeda, provider, mergedDivs);
                }
                AssetHistory h = new AssetHistory(mergedPrices, mergedDivs, latest, liq, displayName);
                historyCache.put(cleanTicker, new CachedHistory(h, Instant.now()));
                return;
            }
        }

        // Fallback deterministico de 5 anos salvo no SQLite (sem refazer download).
        AssetHistory fallback = buildOfflineFallbackHistory5y(cleanTicker, fallbackPrice, fallbackAnnualDividend);
        if (!fallback.prices().isEmpty()) {
            historyRepository.upsertPrices(cleanTicker, moeda, "Snapshot Offline 5y", fallback.prices());
        }
        if (!fallback.dividends().isEmpty()) {
            historyRepository.upsertDividends(cleanTicker, moeda, "Snapshot Offline 5y", fallback.dividends());
        }
        historyCache.put(cleanTicker, new CachedHistory(fallback, Instant.now()));
    }

    // Fundamentos ao vivo: Brapi (cotacao/LPA/ROE/dividendos) + Fundamentus (LPA, VPA, ROE, DY, Div.Liq/EBITDA).
    // Yahoo so entra como ultimo recurso (cotacao/dividendos). Dado ausente => campo em missingFields (nunca valor padrao).
    @Override
    public Optional<AssetFundamentals> fetchLiveFundamentals(String ticker) {
        String clean = normalizeTicker(ticker);
        if (clean.isBlank()) {
            return Optional.empty();
        }
        if (isGlobalTicker(clean)) {
            return fetchGlobalSnapshot(clean);
        }
        if (!enabled) {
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

    @Override
    public Optional<AssetFundamentals> fetchGlobalSnapshot(String ticker) {
        String clean = normalizeTicker(ticker);
        if (clean.isBlank()) {
            return Optional.empty();
        }
        Optional<GlobalAssetUniverse.GlobalSeed> seedOpt = GlobalAssetUniverse.find(clean);
        if (!enabled) {
            return seedOpt.map(s -> s.toFundamentals("Global Universe (snapshot)"));
        }

        Double livePrice = fetchGlobalApiPrice(clean).orElse(null);
        Optional<AssetHistory> yahoo = fetchYahooHistory(clean, "1y", "1mo");
        if (livePrice == null && yahoo.isPresent() && yahoo.get().latestPrice().signum() > 0) {
            livePrice = yahoo.get().latestPrice().doubleValue();
        }
        Double liveDpa = null;
        if (yahoo.isPresent() && !yahoo.get().dividends().isEmpty()) {
            LocalDate cutoff = LocalDate.now().minusMonths(12);
            liveDpa = yahoo.get().dividends().stream()
                    .filter(d -> {
                        try {
                            return !LocalDate.parse(d.date()).isBefore(cutoff);
                        } catch (Exception e) {
                            return false;
                        }
                    })
                    .mapToDouble(d -> d.amount().doubleValue())
                    .sum();
        }

        if (seedOpt.isPresent()) {
            GlobalAssetUniverse.GlobalSeed s = seedOpt.get();
            double price = (livePrice != null && livePrice > 0) ? livePrice : s.refPriceUsd();
            double dpa = (liveDpa != null && liveDpa > 0) ? liveDpa : s.dpaUsd();
            double dy = price > 0 ? dpa / price : (s.dyPct() / 100.0);
            double payout = s.epsUsd() > 0 ? dpa / s.epsUsd() : 0.0;
            double liq = yahoo.isPresent() && yahoo.get().dailyLiquidity().doubleValue() > 0
                    ? yahoo.get().dailyLiquidity().doubleValue() : s.dailyLiquidityUsd();
            String source = (livePrice != null && livePrice > 0) ? "Yahoo Global + Curadoria" : "Global Universe (snapshot)";
            return Optional.of(new AssetFundamentals(
                    s.ticker(), s.name(), s.assetType(), s.sector(), s.financialSector(), false, true,
                    price, s.vpaUsd(), s.epsUsd(), dpa, dy, s.roe(), s.roe(),
                    s.divLiqEbitda(), s.assetType() == AssetType.STOCK_US ? 1.5 : 0.0, payout,
                    false, false, false, false, 0, 0.0, liq, 0.0, 0.0, 0.05,
                    s.catalysts(), s.risks(), source, LocalDate.now().toString(), Set.of(), "USD"
            ));
        }

        // Ativo global desconhecido fora da lista curada: sem fundamentos => INCONCLUSIVO.
        if (livePrice == null || livePrice <= 0) {
            return Optional.empty();
        }
        String name = yahoo.map(AssetHistory::displayName).orElse(clean);
        double dpa = liveDpa != null ? liveDpa : 0.0;
        double liq = yahoo.map(h -> h.dailyLiquidity().doubleValue()).orElse(0.0);
        return Optional.of(new AssetFundamentals(
                clean, name, AssetType.STOCK_US, "US Equity", false, false, true,
                livePrice, 0.0, 0.0, dpa, dpa / livePrice, 0.0, 0.0,
                0.0, 0.0, 0.0, false, false, false, false, 0, 0.0, liq, 0.0, 0.0, 0.05,
                "Ativo global consultado via Yahoo Finance.",
                "Fundamentos completos indisponiveis na fonte gratuita (avaliacao INCONCLUSIVA).",
                "Yahoo Global", LocalDate.now().toString(),
                Set.of(AssetFundamentals.LPA, AssetFundamentals.ROE, AssetFundamentals.DIV_LIQ_EBITDA, AssetFundamentals.VPA),
                "USD"
        ));
    }

    private Optional<Double> fetchGlobalApiPrice(String ticker) {
        if (globalApiUrl.isBlank() || globalApiKey.isBlank()) {
            return Optional.empty();
        }
        try {
            String sep = globalApiUrl.contains("?") ? "&" : "?";
            String url = globalApiUrl + sep + "symbol=" + ticker + "&apikey=" + globalApiKey;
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
            JsonNode root = objectMapper.readTree(res.body());
            if (root.isArray() && !root.isEmpty()) root = root.get(0);
            for (String field : List.of("price", "c", "regularMarketPrice", "close")) {
                JsonNode n = root.get(field);
                if (n != null && n.isNumber() && n.asDouble() > 0) {
                    return Optional.of(n.asDouble());
                }
            }
            return Optional.empty();
        } catch (Exception ignored) {
            return Optional.empty();
        }
    }

    private Optional<AssetHistory> fetchYahooHistory(String ticker) {
        return fetchYahooHistory(ticker, "1y", "1mo");
    }

    private Optional<AssetHistory> fetchYahooHistory(String ticker, String range, String interval) {
        Optional<AssetHistory> r = fetchYahooFrom(yahooChartUrl, ticker, range, interval);
        return r.isPresent() ? r : fetchYahooFrom(yahooChartUrl.replace("query1", "query2"), ticker, range, interval);
    }

    private Optional<AssetHistory> fetchYahooFrom(String baseUrl, String ticker, String range, String interval) {
        try {
            boolean isGlobal = isGlobalTicker(ticker);
            String symbol = (isGlobal || ticker.endsWith(".SA")) ? ticker : ticker + ".SA";
            String url = baseUrl + "/" + symbol + "?range=" + range + "&interval=" + interval + "&events=div";

            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("User-Agent", USER_AGENT)
                    .timeout(Duration.ofSeconds(6))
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

            Map<String, PricePoint> priceByDate = new LinkedHashMap<>();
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
                            priceByDate.put(d.toString(), new PricePoint(d.toString(), scale2(closeVal)));
                        }
                    }
                }
            }
            List<PricePoint> prices = new ArrayList<>(priceByDate.values());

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
                    dividends.add(new DividendPoint(d.toString(),
                            BigDecimal.valueOf(rd.amount()).setScale(4, RoundingMode.HALF_UP)));
                }
            }

            BigDecimal latestPrice = regularPrice > 0
                    ? scale2(regularPrice)
                    : (prices.isEmpty() ? BigDecimal.ZERO : prices.get(prices.size() - 1).price());
            BigDecimal dailyLiquidity = scale2(regularPrice * regularVol);

            AssetHistory history = new AssetHistory(prices, dividends, latestPrice, dailyLiquidity, cleanName(name, ticker));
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

    // Serie de 5 anos via Brapi (fonte principal B3 fallback).
    private Optional<AssetHistory> fetchBrapiHistory5y(String ticker) {
        Optional<JsonNode> opt = brapiItem(ticker, "range=5y&interval=1wk&dividends=true");
        if (opt.isEmpty()) return Optional.empty();
        JsonNode item = opt.get();
        Map<String, PricePoint> priceMap = new LinkedHashMap<>();
        for (JsonNode p : item.path("historicalDataPrice")) {
            double close = p.path("close").asDouble(0.0);
            long ts = p.path("date").asLong(0);
            if (close > 0 && ts > 0) {
                LocalDate ld = Instant.ofEpochSecond(ts).atZone(ZoneOffset.UTC).toLocalDate();
                priceMap.put(ld.toString(), new PricePoint(ld.toString(), scale2(close)));
            }
        }
        List<PricePoint> prices = new ArrayList<>(priceMap.values());
        if (prices.size() < 6) return Optional.empty();
        double reg = item.path("regularMarketPrice").asDouble(0.0);
        BigDecimal latest = reg > 0 ? scale2(reg) : prices.get(prices.size() - 1).price();
        BigDecimal liq = scale2(reg * item.path("regularMarketVolume").asDouble(0.0));
        String name = cleanName(item.path("longName").asText(item.path("shortName").asText(ticker)), ticker);
        List<DividendPoint> divs = parseBrapiDividendsIso(item, LocalDate.now().minusYears(5));
        return Optional.of(new AssetHistory(prices, divs, latest, liq, name));
    }

    private List<DividendPoint> parseBrapiDividendsIso(JsonNode item, LocalDate limit) {
        List<DividendPoint> out = new ArrayList<>();
        JsonNode arr = item.path("dividendsData").path("cashDividends");
        if (!arr.isArray()) return out;
        List<RawDiv> raw = new ArrayList<>();
        for (JsonNode d : arr) {
            String date = d.path("paymentDate").asText(d.path("lastDatePrior").asText(""));
            double rate = d.path("rate").asDouble(0.0);
            if (date.length() < 10 || rate <= 0) continue;
            try {
                LocalDate ld = LocalDate.parse(date.substring(0, 10));
                if (ld.isBefore(limit) || ld.isAfter(LocalDate.now().plusYears(1))) continue;
                raw.add(new RawDiv(ld.atStartOfDay().toEpochSecond(ZoneOffset.UTC), rate));
            } catch (Exception ignored) {
            }
        }
        raw.sort(Comparator.comparingLong(RawDiv::ts));
        for (RawDiv r : raw) {
            LocalDate d = Instant.ofEpochSecond(r.ts()).atZone(ZoneOffset.UTC).toLocalDate();
            out.add(new DividendPoint(d.toString(), BigDecimal.valueOf(r.amount()).setScale(4, RoundingMode.HALF_UP)));
        }
        return out;
    }

    private AssetHistory buildOfflineFallbackHistory5y(String ticker, double basePrice, double annualDiv) {
        // Ultimo recurso offline: serie plana de 5 anos (semanal + ultimos 30 dias diarios) sem oscilacao inventada.
        double p = basePrice > 0 ? basePrice : 0.0;
        LocalDate today = LocalDate.now();
        Map<String, PricePoint> priceMap = new LinkedHashMap<>();
        if (p > 0) {
            LocalDate start = today.minusYears(5);
            for (LocalDate d = start; d.isBefore(today.minusDays(30)); d = d.plusWeeks(1)) {
                priceMap.put(d.toString(), new PricePoint(d.toString(), scale2(p)));
            }
            for (LocalDate d = today.minusDays(30); !d.isAfter(today); d = d.plusDays(1)) {
                priceMap.put(d.toString(), new PricePoint(d.toString(), scale2(p)));
            }
        }

        List<DividendPoint> divs = new ArrayList<>();
        if (annualDiv > 0) {
            boolean monthlyPayer = (ticker.endsWith("11") && !KNOWN_STOCK_UNITS.contains(ticker))
                    || Set.of("O", "STAG", "MAIN", "JEPI", "SGOV", "BND").contains(ticker);
            int payoutsPerYear = monthlyPayer ? 12 : 4;
            BigDecimal each = BigDecimal.valueOf(annualDiv / payoutsPerYear).setScale(4, RoundingMode.HALF_UP);
            int stepMonths = 12 / payoutsPerYear;
            LocalDate cursor = today.minusYears(5).withDayOfMonth(15);
            while (!cursor.isAfter(today)) {
                divs.add(new DividendPoint(cursor.toString(), each));
                cursor = cursor.plusMonths(stepMonths);
            }
        }
        return new AssetHistory(new ArrayList<>(priceMap.values()), divs, scale2(p), BigDecimal.ZERO, ticker);
    }


    public static boolean isB3StockTicker(String ticker) {
        if (ticker == null || ticker.isBlank()) return false;
        String clean = ticker.trim().toUpperCase(Locale.ROOT);
        if (KNOWN_STOCK_UNITS.contains(clean)) return true;
        return clean.matches("^[A-Z]{4}[345678]$");
    }

    public static AssetType classifyAssetType(String ticker, String name) {
        Optional<GlobalAssetUniverse.GlobalSeed> global = GlobalAssetUniverse.find(ticker);
        if (global.isPresent()) {
            return global.get().assetType();
        }
        if (isGlobalTicker(ticker)) {
            return AssetType.STOCK_US;
        }
        String cleanTicker = ticker == null ? "" : ticker.trim().toUpperCase(Locale.ROOT);
        if (isB3StockTicker(cleanTicker)) {
            return AssetType.ACAO;
        }
        String upper = (name == null ? "" : name).toUpperCase();
        boolean looksLikeFii = (cleanTicker.endsWith("11") && !KNOWN_STOCK_UNITS.contains(cleanTicker))
                || upper.contains("FII")
                || upper.contains("FUNDO IMOB")
                || upper.contains("FUNDO DE INVESTIMENTO IMOB");
        if (!looksLikeFii) {
            return AssetType.ACAO;
        }
        if (upper.contains("CRI") || upper.contains("RECEB") || upper.contains("RENDA")
                || upper.contains("PAPEL") || upper.contains("KINEA") || upper.contains("CRED")) {
            return AssetType.FII_PAPEL;
        }
        return AssetType.FII_TIJOLO;
    }

    public static boolean isB3Ticker(String ticker) {
        if (ticker == null || ticker.isBlank()) return false;
        return ticker.trim().toUpperCase(Locale.ROOT).matches("^[A-Z]{4}\\d{1,2}B?$");
    }

    public static boolean isGlobalTicker(String ticker) {
        if (ticker == null || ticker.isBlank()) return false;
        String t = ticker.trim().toUpperCase(Locale.ROOT);
        if (GlobalAssetUniverse.contains(t)) return true;
        if (t.startsWith("TESOURO-") || t.startsWith("CDB-") || t.startsWith("LCI-")
                || t.startsWith("LCA-") || t.startsWith("CRI-") || t.startsWith("FUNDO-")) {
            return false;
        }
        if (isB3Ticker(t)) return false;
        return t.matches("^[A-Z]{1,5}(-[A-Z]{1,2})?$");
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
        String t = raw.trim().toUpperCase(Locale.ROOT);
        if (t.endsWith(".SA")) {
            t = t.substring(0, t.length() - 3);
        }
        // Converte BRK.B -> BRK-B antes de sanitizar
        if (t.matches("^[A-Z]{1,5}\\.[A-Z]{1,2}$")) {
            t = t.replace('.', '-');
        }
        if (t.startsWith("TESOURO-") || t.startsWith("CDB-") || t.startsWith("LCI-")
                || t.startsWith("LCA-") || t.startsWith("CRI-") || t.startsWith("FUNDO-")) {
            return t.replaceAll("[^A-Z0-9-]", "");
        }
        t = t.replaceAll("[^A-Z0-9-]", "");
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
