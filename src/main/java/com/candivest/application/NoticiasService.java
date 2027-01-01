package com.candivest.application;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.MarketCatalogItem;
import com.candivest.domain.model.NoticiaItem;
import com.candivest.domain.model.NoticiasResponse;
import com.candivest.domain.model.TipoAtivo;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.MarketCatalogRepository;
import com.candivest.infrastructure.persistence.NoticiasCacheRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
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
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

@Service
public class NoticiasService {

    public static final String CHAVE_MERCADO = "MERCADO_GERAL";
    public static final Duration TTL_MERCADO = Duration.ofMinutes(45);
    public static final Duration TTL_ATIVO = Duration.ofHours(2);
    public static final Duration RETENTION_DAYS = Duration.ofDays(7);
    private static final Duration HTTP_TIMEOUT = Duration.ofSeconds(4);

    private static final int MAX_MERCADO_ITEMS = 10;
    private static final int MAX_ATIVO_ITEMS = 8;

    private static final String MARKET_QUERY =
            "mercado financeiro OR Ibovespa OR B3 OR Selic OR Wall Street";

    private static final String GOOGLE_NEWS_PT_BR =
            "https://news.google.com/rss/search?q=%s&hl=pt-BR&gl=BR&ceid=BR:pt-419";
    private static final String GOOGLE_NEWS_EN_US =
            "https://news.google.com/rss/search?q=%s&hl=en-US&gl=US&ceid=US:en";

    private static final Pattern HTML_TAG_PATTERN = Pattern.compile("<[^>]+>");
    private static final Pattern WHITESPACE_PATTERN = Pattern.compile("\\s+");
    private static final Pattern NON_ALNUM_PATTERN = Pattern.compile("[^a-z0-9\\s]");
    private static final Pattern CORPORATE_SUFFIX_PATTERN = Pattern.compile(
            "(?i)\\b(s\\.?a\\.?|s/a|ltda\\.?|inc\\.?|corp\\.?|corporation|co\\.?|ltd\\.?|plc|llc|n\\.?v\\.?|holdings?|" +
            "fundo de investimento imobiliario|fundo de investimento|fii|fic fi|fi|etf|on|pn|pna|pnb|unt|nm|n1|n2|ed|ej)\\b"
    );
    private static final Set<String> STOP_TOKENS = Set.of(
            "de", "da", "do", "dos", "das", "the", "and", "for", "com", "cia", "companhia", "grupo", "fundo", "trust", "real", "estate"
    );

    @FunctionalInterface
    public interface RssFetcher {
        Optional<String> fetch(String url);
    }

    private final NoticiasCacheRepository cacheRepository;
    private final MarketCatalogRepository catalogRepository;
    private final FundamentalRepository fundamentalRepository;
    private final boolean marketEnabled;
    private final Clock clock;
    private final RssFetcher rssFetcher;

    @Autowired
    public NoticiasService(
            NoticiasCacheRepository cacheRepository,
            MarketCatalogRepository catalogRepository,
            FundamentalRepository fundamentalRepository,
            @Value("${candivest.market.enabled:true}") boolean marketEnabled
    ) {
        this(cacheRepository, catalogRepository, fundamentalRepository, marketEnabled, Clock.systemUTC(), defaultHttpFetcher());
    }

    public NoticiasService(
            NoticiasCacheRepository cacheRepository,
            MarketCatalogRepository catalogRepository,
            FundamentalRepository fundamentalRepository,
            boolean marketEnabled,
            Clock clock,
            RssFetcher rssFetcher
    ) {
        this.cacheRepository = cacheRepository;
        this.catalogRepository = catalogRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.marketEnabled = marketEnabled;
        this.clock = clock;
        this.rssFetcher = rssFetcher;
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
                return Optional.empty();
            } catch (Exception e) {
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

        try {
            String url = String.format(GOOGLE_NEWS_PT_BR, encodeQuery(MARKET_QUERY));
            Optional<String> xmlOpt = rssFetcher.fetch(url);
            if (xmlOpt.isPresent()) {
                List<NoticiaItem> parsed = parseRssXml(xmlOpt.get(), CHAVE_MERCADO, now);
                List<NoticiaItem> deduped = deduplicateAndSort(parsed, MAX_MERCADO_ITEMS);
                if (!deduped.isEmpty()) {
                    cacheRepository.replaceForChaveAndPurgeOld(CHAVE_MERCADO, deduped, now.minus(RETENTION_DAYS));
                    return new NoticiasResponse(CHAVE_MERCADO, now.toString(), false, deduped);
                }
            }
        } catch (Exception ignored) {
            // Fallback seguro para o ultimo cache SQLite abaixo.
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
        String ptQuery = buildAssetQuery(ticker, meta.cleanName(), false);
        List<NoticiaItem> collected = new ArrayList<>();
        boolean anyFetchSucceeded = false;

        try {
            String ptUrl = String.format(GOOGLE_NEWS_PT_BR, encodeQuery(ptQuery));
            Optional<String> ptXml = rssFetcher.fetch(ptUrl);
            if (ptXml.isPresent()) {
                anyFetchSucceeded = true;
                collected.addAll(parseRssXml(ptXml.get(), ticker, now));
            }
        } catch (Exception ignored) {
            // Continua para eventual consulta em ingles ou fallback de cache.
        }

        List<NoticiaItem> filtered = filterRelevantForAsset(collected, ticker, meta.cleanName());

        if (meta.isGlobal() && filtered.size() < 4) {
            try {
                String enQuery = buildAssetQuery(ticker, meta.cleanName(), true);
                String enUrl = String.format(GOOGLE_NEWS_EN_US, encodeQuery(enQuery));
                Optional<String> enXml = rssFetcher.fetch(enUrl);
                if (enXml.isPresent()) {
                    anyFetchSucceeded = true;
                    List<NoticiaItem> enParsed = parseRssXml(enXml.get(), ticker, now);
                    collected.addAll(enParsed);
                    filtered = filterRelevantForAsset(collected, ticker, meta.cleanName());
                }
            } catch (Exception ignored) {
                // Fallback seguro.
            }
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

    private boolean isFresh(Optional<Instant> latestFetch, Instant now, Duration ttl) {
        if (latestFetch.isEmpty()) {
            return false;
        }
        Instant fetched = latestFetch.get();
        return !fetched.isAfter(now) && Duration.between(fetched, now).compareTo(ttl) < 0;
    }

    private record AssetMeta(String cleanName, boolean isGlobal) {}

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
        // Remove parenteses explicativos como "(AAPL)" ou " - FII"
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
            boolean matchesTokens = false;
            if (!nameTokens.isEmpty()) {
                if (nameTokens.size() == 1) {
                    String tok = nameTokens.get(0);
                    matchesTokens = tok.length() >= 4 && Pattern.compile("(?<![a-z0-9])" + Pattern.quote(tok) + "(?![a-z0-9])")
                            .matcher(haystack).find();
                } else {
                    int hits = 0;
                    for (String tok : nameTokens) {
                        if (Pattern.compile("(?<![a-z0-9])" + Pattern.quote(tok) + "(?![a-z0-9])").matcher(haystack).find()) {
                            hits++;
                        }
                    }
                    matchesTokens = hits >= Math.min(2, nameTokens.size());
                }
            }

            if (matchesTicker || matchesFullName || matchesTokens) {
                matched.add(item);
            }
        }
        return matched;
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
                Element el = (Element) node;
                String rawTitle = getChildText(el, "title");
                String url = getChildText(el, "link");
                String sourceTag = getChildText(el, "source");
                String pubDateRaw = getChildText(el, "pubDate");
                String descRaw = getChildText(el, "description");

                if (rawTitle.isBlank() || !isSafeHttpUrl(url)) {
                    continue;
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

                results.add(new NoticiaItem(
                        chave,
                        titulo,
                        fonte,
                        url.trim(),
                        resumo,
                        publicadoIso,
                        coletadoIso
                ));
            }
            return results;
        } catch (Exception e) {
            // Rejeita silenciosamente XML malformado ou tentativas de XXE.
            return List.of();
        }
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
        // Google News RSS frequentemente repete exatamente "Titulo Fonte" na description.
        String normDesc = normalizeForMatch(text);
        String normTitle = normalizeForMatch(titulo);
        String normTitleSource = normalizeForMatch(titulo + " " + fonte);
        if (normDesc.equals(normTitle) || normDesc.equals(normTitleSource) || normDesc.startsWith(normTitle) && normDesc.length() <= normTitleSource.length() + 6) {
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
        } catch (Exception e) {
            try {
                return Instant.parse(pubDateRaw.trim()).toString();
            } catch (Exception ignored) {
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
