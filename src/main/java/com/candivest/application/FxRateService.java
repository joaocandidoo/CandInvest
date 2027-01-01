package com.candivest.application;

import com.candivest.infrastructure.persistence.FxRateRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.Optional;

@Service
public class FxRateService {

    private static final Logger log = LoggerFactory.getLogger(FxRateService.class);
    public static final String USD_BRL_PAIR = "USD/BRL";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final DateTimeFormatter PTAX_DATE_FMT = DateTimeFormatter.ofPattern("MM-dd-yyyy");

    public record FxQuote(BigDecimal rate, String rateDate, String provider, String fetchedAtIso) {}

    private final FxRateRepository fxRateRepository;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String yahooChartUrl;
    private final boolean marketEnabled;
    private final BigDecimal defaultUsdBrl;

    private volatile CachedFx memoryCache;
    private volatile Instant failureUntil;

    public FxRateService(
            FxRateRepository fxRateRepository,
            ObjectMapper objectMapper,
            @Value("${candivest.market.yahoo-chart-url:https://query1.finance.yahoo.com/v8/finance/chart}") String yahooChartUrl,
            @Value("${candivest.market.enabled:true}") boolean marketEnabled,
            @Value("${candivest.market.default-usd-brl:5.50}") double defaultUsdBrl
    ) {
        this.fxRateRepository = fxRateRepository;
        this.objectMapper = objectMapper;
        this.yahooChartUrl = yahooChartUrl;
        this.marketEnabled = marketEnabled;
        this.defaultUsdBrl = BigDecimal.valueOf(defaultUsdBrl > 0 ? defaultUsdBrl : 5.50).setScale(4, RoundingMode.HALF_UP);
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    }

    public FxQuote getUsdBrlRate() {
        LocalDate today = LocalDate.now();
        CachedFx mem = this.memoryCache;
        if (mem != null && today.equals(mem.date())) {
            return mem.quote();
        }

        Optional<FxRateRepository.FxRateRow> dbToday = fxRateRepository.findByPairAndDate(USD_BRL_PAIR, today);
        if (dbToday.isPresent()) {
            FxQuote q = new FxQuote(dbToday.get().rate(), dbToday.get().rateDate(), dbToday.get().provider(), dbToday.get().fetchedAt());
            this.memoryCache = new CachedFx(today, q);
            return q;
        }

        Instant retryAfter = this.failureUntil;
        if (marketEnabled && (retryAfter == null || Instant.now().isAfter(retryAfter))) {
            Optional<FxQuote> ptax = fetchPtaxUsdBrl(today);
            if (ptax.isPresent()) {
                fxRateRepository.upsert(USD_BRL_PAIR, today, ptax.get().rate(), ptax.get().provider(), ptax.get().fetchedAtIso());
                this.memoryCache = new CachedFx(today, ptax.get());
                this.failureUntil = null;
                return ptax.get();
            }

            Optional<FxQuote> yahoo = fetchYahooUsdBrl(today);
            if (yahoo.isPresent()) {
                fxRateRepository.upsert(USD_BRL_PAIR, today, yahoo.get().rate(), yahoo.get().provider(), yahoo.get().fetchedAtIso());
                this.memoryCache = new CachedFx(today, yahoo.get());
                this.failureUntil = null;
                return yahoo.get();
            }
            this.failureUntil = Instant.now().plus(Duration.ofMinutes(15));
        }

        Optional<FxRateRepository.FxRateRow> latest = fxRateRepository.findLatest(USD_BRL_PAIR);
        if (latest.isPresent()) {
            return new FxQuote(latest.get().rate(), latest.get().rateDate(), latest.get().provider() + " (cache)", latest.get().fetchedAt());
        }

        return new FxQuote(defaultUsdBrl, today.toString(), "Fallback PTAX (offline)", Instant.now().toString());
    }

    public String normalizeCurrency(String raw) {
        if (raw == null || raw.isBlank()) {
            return "BRL";
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (!norm.equals("BRL") && !norm.equals("USD")) {
            throw new IllegalArgumentException("moeda invalida: " + raw + " (use BRL ou USD).");
        }
        return norm;
    }

    public BigDecimal convert(BigDecimal amount, String from, String to) {
        if (amount == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        String f = normalizeCurrency(from);
        String t = normalizeCurrency(to);
        if (f.equals(t)) {
            return amount.setScale(2, RoundingMode.HALF_UP);
        }
        return convertWithRate(amount, f, t, getUsdBrlRate().rate());
    }

    public BigDecimal convertWithRate(BigDecimal amount, String from, String to, BigDecimal usdBrl) {
        if (amount == null) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        String f = normalizeCurrency(from);
        String t = normalizeCurrency(to);
        if (f.equals(t)) {
            return amount.setScale(2, RoundingMode.HALF_UP);
        }
        BigDecimal rate = (usdBrl != null && usdBrl.compareTo(BigDecimal.ZERO) > 0) ? usdBrl : defaultUsdBrl;
        if (f.equals("USD") && t.equals("BRL")) {
            return amount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
        }
        return amount.divide(rate, 2, RoundingMode.HALF_UP);
    }

    public BigDecimal convertExact(BigDecimal amount, String from, String to, BigDecimal usdBrl, int scale) {
        if (amount == null) {
            return BigDecimal.ZERO;
        }
        String f = normalizeCurrency(from);
        String t = normalizeCurrency(to);
        if (f.equals(t)) {
            return amount.setScale(scale, RoundingMode.HALF_UP);
        }
        BigDecimal rate = (usdBrl != null && usdBrl.compareTo(BigDecimal.ZERO) > 0) ? usdBrl : defaultUsdBrl;
        if (f.equals("USD") && t.equals("BRL")) {
            return amount.multiply(rate).setScale(scale, RoundingMode.HALF_UP);
        }
        return amount.divide(rate, scale, RoundingMode.HALF_UP);
    }

    private Optional<FxQuote> fetchPtaxUsdBrl(LocalDate today) {
        try {
            String start = today.minusDays(7).format(PTAX_DATE_FMT);
            String end = today.format(PTAX_DATE_FMT);
            String url = "https://olinda.bcb.gov.br/olinda/servico/PTAX/versao/v1/odata/"
                    + "CotacaoDolarPeriodo(dataInicial=@dataInicial,dataFinalCotacao=@dataFinalCotacao)"
                    + "?@dataInicial='" + start + "'&@dataFinalCotacao='" + end + "'"
                    + "&$top=5&$orderby=dataHoraCotacao%20desc&$format=json";
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .timeout(Duration.ofSeconds(4))
                    .GET()
                    .build();
            HttpResponse<String> res = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return Optional.empty();
            }
            JsonNode values = objectMapper.readTree(res.body()).path("value");
            if (!values.isArray() || values.isEmpty()) {
                return Optional.empty();
            }
            double cotacaoVenda = values.get(0).path("cotacaoVenda").asDouble(0.0);
            if (cotacaoVenda <= 0.5 || cotacaoVenda > 20.0) {
                return Optional.empty();
            }
            String dateStr = values.get(0).path("dataHoraCotacao").asText(today.toString());
            if (dateStr.length() >= 10) {
                dateStr = dateStr.substring(0, 10);
            }
            return Optional.of(new FxQuote(
                    BigDecimal.valueOf(cotacaoVenda).setScale(4, RoundingMode.HALF_UP),
                    dateStr,
                    "BCB PTAX",
                    Instant.now().toString()
            ));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Consulta BCB PTAX interrompida: {}", e.getMessage());
            return Optional.empty();
        } catch (IOException | RuntimeException e) {
            log.debug("Falha ao consultar BCB PTAX para USD/BRL: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private Optional<FxQuote> fetchYahooUsdBrl(LocalDate today) {
        try {
            String url = yahooChartUrl + "/USDBRL=X?range=5d&interval=1d";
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
            JsonNode result = objectMapper.readTree(res.body()).path("chart").path("result");
            if (!result.isArray() || result.isEmpty()) {
                return Optional.empty();
            }
            double rate = result.get(0).path("meta").path("regularMarketPrice").asDouble(0.0);
            if (rate <= 0.5 || rate > 20.0) {
                return Optional.empty();
            }
            return Optional.of(new FxQuote(
                    BigDecimal.valueOf(rate).setScale(4, RoundingMode.HALF_UP),
                    today.toString(),
                    "Yahoo USDBRL=X",
                    Instant.now().toString()
            ));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.debug("Consulta Yahoo USDBRL=X interrompida: {}", e.getMessage());
            return Optional.empty();
        } catch (IOException | RuntimeException e) {
            log.debug("Falha ao consultar Yahoo USDBRL=X: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private record CachedFx(LocalDate date, FxQuote quote) {}
}
