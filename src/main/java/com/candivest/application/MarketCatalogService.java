package com.candivest.application;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.MarketCatalogItem;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.TipoAtivo;
import com.candivest.domain.model.Verdict;
import com.candivest.domain.service.PositionCalculator;
import com.candivest.domain.service.ThesisEngine;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.market.GlobalAssetUniverse;
import com.candivest.infrastructure.market.MarketDataProvider;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.MarketCatalogRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.candivest.infrastructure.security.UserContextHolder;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

@Service
public class MarketCatalogService {

    private static final Locale PT_BR = Locale.forLanguageTag("pt-BR");
    private static final double MIN_STOCK_LIQUIDITY_2M = 100_000.0;
    private static final double MIN_FII_LIQUIDITY = 50_000.0;
    private static final int MAX_BDRS = 150;

    private static final Set<String> VALID_SORT_KEYS = Set.of(
            "SCORE", "DY", "MARGEM_SEGURANCA", "PVP", "PL", "ROE", "COTACAO", "LIQUIDEZ", "RENTABILIDADE"
    );

    private static final List<EtfReference> CORE_ETFS = List.of(
            new EtfReference("BOVA11", "iShares Ibovespa Fundo de Indice", "Indice Ibovespa", 125.00, 0.0),
            new EtfReference("IVVB11", "iShares S&P 500 FIC FI Indice IE", "Renda Variavel EUA (S&P 500)", 340.00, 0.0),
            new EtfReference("DIVO11", "It Now IDIV Fundo de Indice", "Acoes Pagadoras de Dividendos", 95.00, 0.0),
            new EtfReference("NDIV11", "Nu Renda Ibov Smart Dividendos", "Dividendos Mensais B3", 108.00, 7.80),
            new EtfReference("SMAL11", "iShares BM&FBovespa Small Cap", "Small Caps B3", 98.00, 0.0),
            new EtfReference("WRLD11", "Investo FTSE Global Equities ETF", "Acoes Globais (VT)", 115.00, 0.0),
            new EtfReference("NASD11", "Trend ETF Nasdaq 100", "Tecnologia EUA (Nasdaq 100)", 18.50, 0.0),
            new EtfReference("SPXI11", "It Now S&P500 TRN Fundo de Indice", "Renda Variavel EUA (S&P 500)", 365.00, 0.0),
            new EtfReference("IMAB11", "It Now IMA-B Fundo de Indice", "Renda Fixa IPCA+ (IMA-B)", 102.00, 0.0),
            new EtfReference("B5P211", "It Now IMA-B5 P2 Fundo de Indice", "Renda Fixa IPCA+ Curto", 92.00, 0.0),
            new EtfReference("IRFM11", "It Now IRF-M P2 Fundo de Indice", "Renda Fixa Prefixada", 85.00, 0.0),
            new EtfReference("LFTS11", "Investo Teva Tesouro Selic ETF", "Renda Fixa Pos-Fixada (Selic)", 128.00, 0.0),
            new EtfReference("GOLD11", "Trend ETF LBMA Ouro", "Protecao / Ouro", 17.50, 0.0),
            new EtfReference("HASH11", "Hashdex Nasdaq Crypto Index", "Criptoativos Regulados", 62.00, 0.0),
            new EtfReference("FIXA11", "Mirae Asset Renda Fixa Pre", "Renda Fixa Prefixada", 15.20, 0.0)
    );

    private record EtfReference(String ticker, String name, String sector, double fallbackPrice, double estDyPct) {}

    public record MacroRatesDto(double selicPct, double cdiPct, double ipcaPct, double ntnbRealPct) {}

    public record QuickQuoteResponse(
            String ticker,
            String name,
            TipoAtivo tipoAtivo,
            String moeda,
            BigDecimal price,
            String updatedAt
    ) {}

    public record SyncResult(
            String status,
            String syncedAtIso,
            long durationMs,
            int totalCatalogo,
            MacroRatesDto macroRates,
            Map<String, Long> totaisPorClasse,
            Map<String, Long> totaisPorVeredito,
            List<String> avisos
    ) {}

    public record OportunidadesResponse(
            String syncedAtIso,
            boolean syncInProgress,
            MacroRatesDto macroRates,
            int totalCatalogo,
            int totalFiltrado,
            int pagina,
            int limite,
            int totalPaginas,
            Map<String, Long> totaisPorClasse,
            Map<String, Long> totaisPorVeredito,
            List<String> setoresDisponiveis,
            List<MarketCatalogItem> items,
            BigDecimal fxRateUsdBrl,
            BigDecimal usTreasury10y
    ) {}

    public record GlobalOportunidadesResponse(
            String syncedAtIso,
            boolean syncInProgress,
            BigDecimal fxRateUsdBrl,
            String fxRateProvider,
            String fxRateDate,
            BigDecimal usTreasury10y,
            int totalGlobal,
            int totalFiltrado,
            int pagina,
            int tamanho,
            int totalPaginas,
            Map<String, Long> totaisPorSubClasse,
            Map<String, Long> totaisPorTag,
            Map<String, Long> totaisPorVeredito,
            List<String> setoresDisponiveis,
            List<MarketCatalogItem> items
    ) {}

    private final MarketCatalogRepository catalogRepository;
    private final FundamentalRepository fundamentalRepository;
    private final TradeRepository tradeRepository;
    private final PositionCalculator positionCalculator;
    private final MarketDataProvider marketDataProvider;
    private final FxRateService fxRateService;
    private final ThesisEngine thesisEngine;
    private final ThesisConfig config;

    private final AtomicBoolean syncing = new AtomicBoolean(false);
    private final ExecutorService bgExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "candivest-catalog-sync");
        t.setDaemon(true);
        return t;
    });

    public MarketCatalogService(
            MarketCatalogRepository catalogRepository,
            FundamentalRepository fundamentalRepository,
            TradeRepository tradeRepository,
            PositionCalculator positionCalculator,
            MarketDataProvider marketDataProvider,
            FxRateService fxRateService,
            ThesisEngine thesisEngine,
            ThesisConfig config
    ) {
        this.catalogRepository = catalogRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.tradeRepository = tradeRepository;
        this.positionCalculator = positionCalculator;
        this.marketDataProvider = marketDataProvider;
        this.fxRateService = fxRateService;
        this.thesisEngine = thesisEngine;
        this.config = config;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        ensureSeedCatalogPopulated();
        if (marketDataProvider.isMarketEnabled()) {
            bgExecutor.submit(() -> {
                try {
                    syncFullCatalog();
                } catch (Exception ignored) {
                    // Nunca interrompe startup se alguma API externa estiver indisponivel.
                }
            });
        }
    }

    public void ensureSeedCatalogPopulated() {
        int total = catalogRepository.count();
        long globalCount = catalogRepository.countByTipoAtivo().getOrDefault(TipoAtivo.GLOBAL.name(), 0L);
        boolean badFixedIncome = catalogRepository.hasNegativeFixedIncomeRate();
        if (total > 0
                && globalCount >= GlobalAssetUniverse.all().size()
                && !catalogRepository.hasStaleGlobalValuation()
                && !catalogRepository.hasMissingGlobalTags()
                && !badFixedIncome) {
            return;
        }
        MacroRatesDto macro = resolveMacroRates(false);
        String nowIso = Instant.now().toString();
        Map<String, MarketCatalogItem> items = new LinkedHashMap<>();

        if (total == 0) {
            for (AssetFundamentals f : fundamentalRepository.findAllAsMap().values()) {
                items.put(f.ticker(), evaluateFundamentalsToCatalog(f, f.referencePrice(), null, nowIso));
            }
            addFixedIncomeAndFunds(items, macro, nowIso);
            addFallbackEtfsIfMissing(items, macro, nowIso);
        } else if (badFixedIncome) {
            addFixedIncomeAndFunds(items, macro, nowIso);
        }
        addGlobalAssets(items, false, nowIso);
        catalogRepository.upsertBatch(items.values());
    }

    public SyncResult syncFullCatalog() {
        long start = System.currentTimeMillis();
        List<String> avisos = new ArrayList<>();
        if (!syncing.compareAndSet(false, true)) {
            MacroRatesDto macro = resolveMacroRates(false);
            return new SyncResult(
                    "EM_ANDAMENTO",
                    catalogRepository.findLastUpdatedAt().orElse(Instant.now().toString()),
                    0L,
                    catalogRepository.count(),
                    macro,
                    catalogRepository.countByTipoAtivo(),
                    catalogRepository.countByVerdict(),
                    List.of("Sincronizacao em lote ja esta em execucao.")
            );
        }

        try {
            MacroRatesDto macro = resolveMacroRates(true);
            String nowIso = Instant.now().toString();
            Map<String, AssetFundamentals> localFunds = fundamentalRepository.findAllAsMap();
            Map<String, MarketCatalogItem> catalog = new LinkedHashMap<>();

            List<MarketDataProvider.FundamentusStockRow> fndStocks = List.of();
            List<MarketDataProvider.FundamentusFiiRow> fndFiis = List.of();
            List<MarketDataProvider.BrapiListRow> brapiStocks = List.of();
            List<MarketDataProvider.BrapiListRow> brapiFunds = List.of();
            List<MarketDataProvider.BrapiListRow> brapiBdrs = List.of();

            if (marketDataProvider.isMarketEnabled()) {
                ExecutorService pool = Executors.newFixedThreadPool(5);
                try {
                    CompletableFuture<List<MarketDataProvider.FundamentusStockRow>> f1 =
                            CompletableFuture.supplyAsync(marketDataProvider::fetchFundamentusStocksTable, pool);
                    CompletableFuture<List<MarketDataProvider.FundamentusFiiRow>> f2 =
                            CompletableFuture.supplyAsync(marketDataProvider::fetchFundamentusFiisTable, pool);
                    CompletableFuture<List<MarketDataProvider.BrapiListRow>> f3 =
                            CompletableFuture.supplyAsync(() -> marketDataProvider.fetchBrapiQuoteList("stock"), pool);
                    CompletableFuture<List<MarketDataProvider.BrapiListRow>> f4 =
                            CompletableFuture.supplyAsync(() -> marketDataProvider.fetchBrapiQuoteList("fund"), pool);
                    CompletableFuture<List<MarketDataProvider.BrapiListRow>> f5 =
                            CompletableFuture.supplyAsync(() -> marketDataProvider.fetchBrapiQuoteList("bdr"), pool);

                    fndStocks = safeGet(f1, 16, avisos, "Fundamentus Acoes");
                    fndFiis = safeGet(f2, 16, avisos, "Fundamentus FIIs");
                    brapiStocks = safeGet(f3, 14, avisos, "Brapi Acoes");
                    brapiFunds = safeGet(f4, 14, avisos, "Brapi Fundos/ETFs");
                    brapiBdrs = safeGet(f5, 14, avisos, "Brapi BDRs");
                } finally {
                    pool.shutdownNow();
                }
            }

            Map<String, MarketDataProvider.BrapiListRow> brapiStockByTicker = new HashMap<>();
            for (var r : brapiStocks) brapiStockByTicker.put(r.ticker(), r);
            Map<String, MarketDataProvider.BrapiListRow> brapiFundByTicker = new HashMap<>();
            for (var r : brapiFunds) brapiFundByTicker.put(r.ticker(), r);

            // 1. Acoes da B3 via Fundamentus resultado.php (com enriquecimento de nome/setor via Brapi)
            for (var row : fndStocks) {
                boolean isLocal = localFunds.containsKey(row.ticker());
                if (!isLocal && row.liquidity2m() < MIN_STOCK_LIQUIDITY_2M) {
                    continue;
                }
                if (isLocal) {
                    AssetFundamentals rich = localFunds.get(row.ticker());
                    catalog.put(row.ticker(), evaluateFundamentalsToCatalog(rich, row.price(), row.pl(), nowIso));
                } else {
                    MarketDataProvider.BrapiListRow br = brapiStockByTicker.get(row.ticker());
                    catalog.put(row.ticker(), buildStockFromFundamentus(row, br, nowIso));
                }
            }

            // Fallback de Acoes via Brapi se Fundamentus nao respondeu
            if (fndStocks.isEmpty()) {
                for (var br : brapiStocks) {
                    if (br.close() <= 0 || br.volume() <= 0) continue;
                    if (localFunds.containsKey(br.ticker())) {
                        AssetFundamentals rich = localFunds.get(br.ticker());
                        catalog.put(br.ticker(), evaluateFundamentalsToCatalog(rich, br.close(), null, nowIso));
                    } else if (TipoAtivo.classify(br.ticker(), AssetType.ACAO) == TipoAtivo.ACAO) {
                        catalog.put(br.ticker(), buildFallbackEquityFromBrapi(br, TipoAtivo.ACAO, nowIso, macro));
                    }
                }
            }

            // 2. FIIs da B3 via Fundamentus fii_resultado.php
            for (var row : fndFiis) {
                boolean isLocal = localFunds.containsKey(row.ticker());
                if (!isLocal && row.liquidity() < MIN_FII_LIQUIDITY) {
                    continue;
                }
                if (isLocal) {
                    AssetFundamentals rich = localFunds.get(row.ticker());
                    catalog.put(row.ticker(), evaluateFundamentalsToCatalog(rich, row.price(), null, nowIso));
                } else {
                    MarketDataProvider.BrapiListRow br = brapiFundByTicker.get(row.ticker());
                    catalog.put(row.ticker(), buildFiiFromFundamentus(row, br, nowIso));
                }
            }

            // 3. ETFs da B3 via Brapi + referencias principais
            Map<String, EtfReference> etfRefByTicker = new LinkedHashMap<>();
            for (EtfReference ref : CORE_ETFS) etfRefByTicker.put(ref.ticker(), ref);

            for (var br : brapiFunds) {
                String upperName = br.name().toUpperCase(Locale.ROOT);
                boolean isEtf = TipoAtivo.KNOWN_ETFS.contains(br.ticker())
                        || etfRefByTicker.containsKey(br.ticker())
                        || upperName.contains("ETF") || upperName.contains("ISHARES")
                        || upperName.contains("IT NOW") || upperName.contains("INVESTO")
                        || upperName.contains("TREND ETF") || upperName.contains("HASHDEX");
                if (isEtf && !catalog.containsKey(br.ticker())) {
                    EtfReference ref = etfRefByTicker.get(br.ticker());
                    catalog.put(br.ticker(), buildEtfItem(
                            br.ticker(),
                            ref != null ? ref.name() : br.name(),
                            ref != null ? ref.sector() : (br.sector().isBlank() ? "ETF B3" : br.sector()),
                            br.close(),
                            br.volume() * br.close(),
                            ref != null ? ref.estDyPct() : 0.0,
                            "Brapi/B3",
                            macro,
                            nowIso
                    ));
                }
            }
            addFallbackEtfsIfMissing(catalog, macro, nowIso);

            // 4. BDRs da B3 via Brapi
            int bdrCount = 0;
            for (var br : brapiBdrs) {
                if (bdrCount >= MAX_BDRS) break;
                if (br.close() <= 0) continue;
                if (br.volume() <= 0 && bdrCount >= 40) continue;
                catalog.put(br.ticker(), buildBdrItem(br, macro, nowIso));
                bdrCount++;
            }

            // 5. Garante todos os ativos de asset_fundamentals locais (Bigdata.com / PDFs) no catalogo
            for (AssetFundamentals f : localFunds.values()) {
                catalog.putIfAbsent(f.ticker(), evaluateFundamentalsToCatalog(f, f.referencePrice(), null, nowIso));
            }

            // 6. Tesouro Direto, Renda Fixa Bancaria e Fundos (com taxas oficiais BCB)
            addFixedIncomeAndFunds(catalog, macro, nowIso);

            // 7. Universo Global em USD (STOCK_US, ETF_US, REIT_US agrupados em TipoAtivo.GLOBAL)
            addGlobalAssets(catalog, marketDataProvider.isMarketEnabled(), nowIso);

            catalogRepository.upsertBatch(catalog.values());

            long durationMs = System.currentTimeMillis() - start;
            return new SyncResult(
                    "OK",
                    nowIso,
                    durationMs,
                    catalogRepository.count(),
                    macro,
                    catalogRepository.countByTipoAtivo(),
                    catalogRepository.countByVerdict(),
                    avisos
            );
        } finally {
            syncing.set(false);
        }
    }

    public OportunidadesResponse searchOpportunities(
            List<String> tiposAtivo,
            List<String> vereditos,
            String setor,
            String busca,
            String ordenarPor,
            Integer limite,
            Integer pagina
    ) {
        return searchOpportunities(tiposAtivo, vereditos, setor, busca, ordenarPor, limite, pagina, null);
    }

    public OportunidadesResponse searchOpportunities(
            List<String> tiposAtivo,
            List<String> vereditos,
            String setor,
            String busca,
            String ordenarPor,
            Integer limite,
            Integer pagina,
            String mercado
    ) {
        ensureSeedCatalogPopulated();

        EnumSet<TipoAtivo> requestedTipos = parseTiposAtivo(tiposAtivo);
        boolean explicitlyAskedGlobal = tiposAtivo != null && tiposAtivo.stream()
                .filter(s -> s != null && !s.isBlank())
                .flatMap(s -> java.util.Arrays.stream(s.split(",")))
                .anyMatch(p -> p.trim().equalsIgnoreCase("GLOBAL"));

        String effectiveMarket;
        if (mercado == null || mercado.isBlank()) {
            effectiveMarket = explicitlyAskedGlobal ? "GLOBAL" : "B3";
        } else {
            effectiveMarket = mercado.trim().toUpperCase(Locale.ROOT);
            if (!Set.of("B3", "GLOBAL", "TODOS").contains(effectiveMarket)) {
                throw new IllegalArgumentException("mercado invalido: " + mercado + " (use B3, GLOBAL ou TODOS).");
            }
        }

        EnumSet<TipoAtivo> tipos = EnumSet.copyOf(requestedTipos);
        if ("B3".equals(effectiveMarket)) {
            tipos.remove(TipoAtivo.GLOBAL);
            if (tipos.isEmpty()) {
                tipos = EnumSet.allOf(TipoAtivo.class);
                tipos.remove(TipoAtivo.GLOBAL);
            }
        } else if ("GLOBAL".equals(effectiveMarket)) {
            tipos = EnumSet.of(TipoAtivo.GLOBAL);
        }

        EnumSet<Verdict> verdicts = parseVerdicts(vereditos);

        String sortKey = (ordenarPor == null || ordenarPor.isBlank())
                ? "SCORE"
                : ordenarPor.trim().toUpperCase(Locale.ROOT);
        if (!VALID_SORT_KEYS.contains(sortKey)) {
            throw new IllegalArgumentException(
                    "ordenarPor invalido: " + sortKey + " (use SCORE, DY, MARGEM_SEGURANCA, PVP, PL, ROE, COTACAO, LIQUIDEZ ou RENTABILIDADE).");
        }

        int effectiveLimit = limite == null ? 25 : Math.max(0, Math.min(limite, 1000));
        int effectivePage = pagina == null ? 1 : Math.max(1, pagina);
        int offset = effectiveLimit == 0 ? 0 : (effectivePage - 1) * effectiveLimit;

        int totalFiltrado = catalogRepository.countFiltered(tipos, verdicts, setor, busca);
        List<MarketCatalogItem> rawItems = catalogRepository.queryFiltered(
                tipos, verdicts, setor, busca, sortKey, effectiveLimit, offset
        );

        Set<String> owned = findOwnedTickers();
        List<MarketCatalogItem> enriched = rawItems.stream()
                .map(i -> i.withInPortfolio(owned.contains(i.ticker())))
                .toList();

        int totalPaginas = effectiveLimit == 0
                ? (totalFiltrado > 0 ? 1 : 0)
                : (int) Math.ceil((double) totalFiltrado / effectiveLimit);

        FxRateService.FxQuote fx = fxRateService.getUsdBrlRate();
        BigDecimal usTreasury10y = scale2(com.candivest.domain.rule.ValuationRule.DEFAULT_TREASURY_10Y * 100.0);

        return new OportunidadesResponse(
                catalogRepository.findLastUpdatedAt().orElse(Instant.now().toString()),
                syncing.get(),
                resolveMacroRates(false),
                catalogRepository.countByMarket(effectiveMarket),
                totalFiltrado,
                effectivePage,
                effectiveLimit,
                totalPaginas,
                catalogRepository.countByTipoAtivoForMarket(effectiveMarket),
                catalogRepository.countByVerdictForMarket(effectiveMarket),
                catalogRepository.listDistinctSectorsForMarket(effectiveMarket),
                enriched,
                fx.rate(),
                usTreasury10y
        );
    }

    public GlobalOportunidadesResponse searchGlobalOpportunities(
            List<String> subClassesRaw,
            String setor,
            String tag,
            List<String> vereditosRaw,
            String busca,
            String ordenarPor,
            Integer pagina,
            Integer tamanho
    ) {
        ensureSeedCatalogPopulated();

        EnumSet<AssetType> subClasses = parseGlobalSubClasses(subClassesRaw);
        EnumSet<Verdict> verdicts = parseVerdicts(vereditosRaw);

        String sortKey = (ordenarPor == null || ordenarPor.isBlank())
                ? "SCORE"
                : ordenarPor.trim().toUpperCase(Locale.ROOT);
        if (!VALID_SORT_KEYS.contains(sortKey)) {
            throw new IllegalArgumentException(
                    "ordenar invalido: " + sortKey + " (use SCORE, DY, PL, ROE, PVP, COTACAO ou LIQUIDEZ).");
        }

        String normalizedTag = (tag == null || tag.isBlank() || tag.trim().equalsIgnoreCase("TODOS"))
                ? null
                : tag.trim().toUpperCase(Locale.ROOT);

        int effectiveSize = tamanho == null ? 20 : Math.max(0, Math.min(tamanho, 500));
        int effectivePage = pagina == null ? 1 : Math.max(1, pagina);
        int offset = effectiveSize == 0 ? 0 : (effectivePage - 1) * effectiveSize;

        EnumSet<TipoAtivo> globalOnly = EnumSet.of(TipoAtivo.GLOBAL);
        int totalFiltrado = catalogRepository.countFilteredAdvanced(
                globalOnly, subClasses, normalizedTag, verdicts, setor, busca
        );
        List<MarketCatalogItem> rawItems = catalogRepository.queryFilteredAdvanced(
                globalOnly, subClasses, normalizedTag, verdicts, setor, busca, sortKey, effectiveSize, offset
        );

        Set<String> owned = findOwnedTickers();
        List<MarketCatalogItem> enriched = rawItems.stream()
                .map(i -> i.withInPortfolio(owned.contains(i.ticker())))
                .toList();

        int totalPaginas = effectiveSize == 0
                ? (totalFiltrado > 0 ? 1 : 0)
                : (int) Math.ceil((double) totalFiltrado / effectiveSize);

        FxRateService.FxQuote fx = fxRateService.getUsdBrlRate();
        BigDecimal usTreasury10y = scale2(com.candivest.domain.rule.ValuationRule.DEFAULT_TREASURY_10Y * 100.0);

        return new GlobalOportunidadesResponse(
                catalogRepository.findLastUpdatedAt().orElse(Instant.now().toString()),
                syncing.get(),
                fx.rate(),
                fx.provider(),
                fx.rateDate(),
                usTreasury10y,
                catalogRepository.countByMarket("GLOBAL"),
                totalFiltrado,
                effectivePage,
                effectiveSize,
                totalPaginas,
                catalogRepository.countByGlobalSubClasse(),
                catalogRepository.countGlobalByTags(List.of("BIG_TECH", "DIVIDENDOS_USD", "RENDA_MENSAL", "DIVIDEND_KING")),
                catalogRepository.countByVerdictForMarket("GLOBAL"),
                catalogRepository.listDistinctSectorsForMarket("GLOBAL"),
                enriched
        );
    }

    public static EnumSet<AssetType> parseGlobalSubClasses(List<String> rawList) {
        EnumSet<AssetType> set = EnumSet.noneOf(AssetType.class);
        if (rawList == null || rawList.isEmpty()) {
            return set;
        }
        for (String raw : rawList) {
            if (raw == null) continue;
            for (String part : raw.split(",")) {
                String t = part.trim().toUpperCase(Locale.ROOT);
                if (t.isEmpty() || t.equals("TODOS")) continue;
                try {
                    AssetType at = AssetType.valueOf(t);
                    if (!at.isGlobal()) {
                        throw new IllegalArgumentException("subClasse invalida para mercado global: " + t + " (use STOCK_US, ETF_US ou REIT_US).");
                    }
                    set.add(at);
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("subClasse invalida: " + t + " (use TODOS, STOCK_US, ETF_US ou REIT_US).");
                }
            }
        }
        return set;
    }

    public List<MarketCatalogItem> queryForContribution(
            EnumSet<TipoAtivo> allowedTypes,
            boolean onlyBuy,
            String sortKey
    ) {
        ensureSeedCatalogPopulated();
        EnumSet<Verdict> verdicts = onlyBuy
                ? EnumSet.of(Verdict.COMPRAR)
                : EnumSet.of(Verdict.COMPRAR, Verdict.AGUARDAR);
        Set<String> owned = findOwnedTickers();
        return catalogRepository.queryFiltered(allowedTypes, verdicts, null, null, sortKey, 0, 0).stream()
                .map(i -> i.withInPortfolio(owned.contains(i.ticker())))
                .toList();
    }

    public Optional<MarketCatalogItem> findByTicker(String ticker) {
        ensureSeedCatalogPopulated();
        return catalogRepository.findByTicker(ticker);
    }

    public Optional<QuickQuoteResponse> getQuickQuote(String rawTicker) {
        String ticker = B3MarketDataClient.normalizeTicker(rawTicker);
        if (ticker.isBlank()) {
            return Optional.empty();
        }
        ensureSeedCatalogPopulated();
        Optional<MarketCatalogItem> catOpt = catalogRepository.findByTicker(ticker);
        if (catOpt.isPresent() && catOpt.get().price() != null && catOpt.get().price().signum() > 0) {
            MarketCatalogItem item = catOpt.get();
            return Optional.of(new QuickQuoteResponse(
                    item.ticker(), item.name(), item.tipoAtivo(), item.moeda(), item.price(), item.updatedAt()
            ));
        }

        AssetFundamentals fund = fundamentalRepository.findAllAsMap().get(ticker);
        if (fund != null && fund.referencePrice() > 0) {
            MarketDataProvider.Quote q = marketDataProvider.getQuote(ticker, fund.referencePrice());
            BigDecimal price = q.price().signum() > 0 ? q.price() : scale2(fund.referencePrice());
            return Optional.of(new QuickQuoteResponse(
                    ticker, fund.name(), TipoAtivo.classify(ticker, fund.assetType()),
                    fund.moeda(), price, q.fetchedAtIso()
            ));
        }

        Optional<AssetFundamentals> live = marketDataProvider.fetchLiveFundamentals(ticker);
        if (live.isPresent() && live.get().referencePrice() > 0) {
            AssetFundamentals f = live.get();
            return Optional.of(new QuickQuoteResponse(
                    f.ticker(), f.name(), TipoAtivo.classify(f.ticker(), f.assetType()),
                    f.moeda(), scale2(f.referencePrice()), Instant.now().toString()
            ));
        }

        MarketDataProvider.Quote q = marketDataProvider.getQuote(ticker, 0.0);
        if (q.price().signum() > 0) {
            boolean isGlobal = B3MarketDataClient.isGlobalTicker(ticker);
            AssetType at = B3MarketDataClient.classifyAssetType(ticker, ticker);
            return Optional.of(new QuickQuoteResponse(
                    ticker, ticker, TipoAtivo.classify(ticker, at),
                    isGlobal ? "USD" : "BRL", q.price(), q.fetchedAtIso()
            ));
        }
        return Optional.empty();
    }

    private void addGlobalAssets(Map<String, MarketCatalogItem> catalog, boolean fetchLive, String nowIso) {
        List<GlobalAssetUniverse.GlobalSeed> seeds = GlobalAssetUniverse.all();
        // Popula todos os 300+ ativos globais imediatamente a partir do universo curado (sem travar startup).
        for (GlobalAssetUniverse.GlobalSeed s : seeds) {
            AssetFundamentals f = s.toFundamentals("Global Universe (USD)");
            catalog.put(s.ticker(), evaluateFundamentalsToCatalog(f, s.refPriceUsd(), null, nowIso));
        }
        if (!fetchLive) {
            return;
        }
        // Em sincronizacao explicita/background, atualiza em lote limitado os ativos mais liquidos sem bloquear o servidor.
        List<GlobalAssetUniverse.GlobalSeed> topBatch = seeds.stream()
                .sorted(Comparator.comparingDouble(GlobalAssetUniverse.GlobalSeed::dailyLiquidityUsd).reversed())
                .limit(32)
                .toList();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        long deadlineMs = System.currentTimeMillis() + 10_000L;
        try {
            List<CompletableFuture<MarketCatalogItem>> futures = topBatch.stream()
                    .map(s -> CompletableFuture.supplyAsync(() -> {
                        AssetFundamentals f = marketDataProvider.fetchGlobalSnapshot(s.ticker())
                                .orElseGet(() -> s.toFundamentals("Global Universe (USD)"));
                        return evaluateFundamentalsToCatalog(f, f.referencePrice(), null, nowIso);
                    }, pool))
                    .toList();
            for (CompletableFuture<MarketCatalogItem> fut : futures) {
                long remaining = Math.max(250L, deadlineMs - System.currentTimeMillis());
                try {
                    MarketCatalogItem item = fut.get(remaining, TimeUnit.MILLISECONDS);
                    if (item != null) {
                        catalog.put(item.ticker(), item);
                    }
                } catch (Exception ignored) {
                    // Mantem snapshot curado em caso de timeout ou rate-limit externo.
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    public MacroRatesDto resolveMacroRates(boolean allowNetwork) {
        double fallbackSelic = config.macro().selicNominal() * 100.0;
        double fallbackCdi = Math.max(0.0, fallbackSelic - 0.10);
        double fallbackIpca = config.macro().ipcaAnual() * 100.0;
        double ntnb = config.macro().ntnbReal() * 100.0;
        if (allowNetwork || marketDataProvider.isMarketEnabled()) {
            Optional<MarketDataProvider.MacroRates> live = marketDataProvider.getOfficialMacroRates();
            if (live.isPresent()) {
                double s = live.get().selicPct();
                double c = live.get().cdiPct();
                double i = live.get().ipcaPct();
                double safeSelic = (s >= 2.0 && s <= 40.0) ? s : fallbackSelic;
                double safeCdi = (c >= 2.0 && c <= 40.0) ? c : Math.max(0.0, safeSelic - 0.10);
                double safeIpca = (i >= -5.0 && i <= 30.0) ? i : fallbackIpca;
                return new MacroRatesDto(
                        round2(safeSelic),
                        round2(safeCdi),
                        round2(safeIpca),
                        round2(ntnb)
                );
            }
        }
        return new MacroRatesDto(round2(fallbackSelic), round2(fallbackCdi), round2(fallbackIpca), round2(ntnb));
    }

    private MarketCatalogItem buildStockFromFundamentus(
            MarketDataProvider.FundamentusStockRow row,
            MarketDataProvider.BrapiListRow brapi,
            String nowIso
    ) {
        String ticker = row.ticker();
        String name = (brapi != null && !brapi.name().isBlank()) ? brapi.name() : ticker;
        boolean financial = B3MarketDataClient.detectFinancialSector(ticker, name);
        boolean cyclical = B3MarketDataClient.detectCyclical(ticker, name);
        String sector = (brapi != null && !brapi.sector().isBlank())
                ? brapi.sector()
                : B3MarketDataClient.inferSectorLabel(AssetType.ACAO, financial, cyclical);

        Double eps = (row.pl() != null && Math.abs(row.pl()) > 0.0001) ? row.price() / row.pl() : null;
        Double vpa = (row.pvp() != null && row.pvp() > 0.0001) ? row.price() / row.pvp() : null;
        Double dy = row.dy();
        Double dpa = dy != null ? Math.max(0.0, dy * row.price()) : null;
        Double roe = row.roe();
        Double divEbitda = B3MarketDataClient.computeDivLiqEbitdaFromRatios(row.pEbit(), row.evEbit(), row.evEbitda());
        if (divEbitda == null && row.divBrutPatrim() != null && row.divBrutPatrim() <= 0.01) {
            divEbitda = 0.0;
        }
        Double payout = (dpa != null && eps != null) ? (eps > 0 ? dpa / eps : 0.0) : null;

        Set<String> missing = new LinkedHashSet<>();
        if (eps == null) missing.add(AssetFundamentals.LPA);
        if (vpa == null) missing.add(AssetFundamentals.VPA);
        if (roe == null) missing.add(AssetFundamentals.ROE);
        if (payout == null) missing.add(AssetFundamentals.PAYOUT);
        if (divEbitda == null && !financial) missing.add(AssetFundamentals.DIV_LIQ_EBITDA);
        if (dpa == null) missing.add(AssetFundamentals.DIVIDENDOS);

        AssetFundamentals fund = new AssetFundamentals(
                ticker, name, AssetType.ACAO, sector, financial, cyclical, true,
                row.price(),
                vpa == null ? 0.0 : vpa,
                eps == null ? 0.0 : eps,
                dpa == null ? 0.0 : dpa,
                dy == null ? 0.0 : Math.max(0.0, dy),
                roe == null ? 0.0 : roe,
                roe == null ? 0.0 : roe,
                divEbitda == null ? 0.0 : divEbitda,
                row.currentRatio() == null ? 0.0 : row.currentRatio(),
                payout == null ? 0.0 : payout,
                false, false, false, false,
                0, 0.0,
                row.liquidity2m(),
                0.0, 0.0, 0.10,
                "Indicadores sincronizados em lote via Fundamentus/B3.",
                cyclical ? "Empresa ciclica (Peter Lynch): avaliar pela media do ciclo." : "Acompanhe balancos trimestrais na CVM.",
                brapi != null ? "Fundamentus/B3 + Brapi" : "Fundamentus/B3",
                LocalDate.now().toString(),
                missing
        );

        return evaluateFundamentalsToCatalog(fund, row.price(), row.pl(), nowIso);
    }

    private MarketCatalogItem buildFiiFromFundamentus(
            MarketDataProvider.FundamentusFiiRow row,
            MarketDataProvider.BrapiListRow brapi,
            String nowIso
    ) {
        String ticker = row.ticker();
        String name = (brapi != null && !brapi.name().isBlank()) ? brapi.name() : ticker + " FII";
        String segUpper = row.segment().toUpperCase(Locale.ROOT);
        AssetType assetType = (segUpper.contains("TITUL") || segUpper.contains("VAL") || segUpper.contains("RECEB")
                || segUpper.contains("PAPEL") || segUpper.contains("CRI") || segUpper.contains("HIBRID"))
                ? AssetType.FII_PAPEL
                : AssetType.FII_TIJOLO;

        Double vpa = (row.pvp() != null && row.pvp() > 0.0001) ? row.price() / row.pvp() : null;
        Double dy = row.dy();
        Double dpa = dy != null ? Math.max(0.0, dy * row.price()) : null;

        Set<String> missing = new LinkedHashSet<>();
        if (vpa == null) missing.add(AssetFundamentals.VPA);
        if (dpa == null) missing.add(AssetFundamentals.DIVIDENDOS);

        AssetFundamentals fund = new AssetFundamentals(
                ticker, name, assetType, "FII " + row.segment(), false, false, true,
                row.price(),
                vpa == null ? 0.0 : vpa,
                0.0,
                dpa == null ? 0.0 : dpa,
                dy == null ? 0.0 : Math.max(0.0, dy),
                0.0, 0.0, 0.0, 0.0, 0.95,
                false, false, false, false,
                0, 0.0,
                row.liquidity(),
                row.vacancy() == null ? 0.0 : Math.max(0.0, row.vacancy()),
                0.10, 0.12,
                "FII listado na B3 com rendimentos mensais isentos para PF.",
                "Avalie relatorio gerencial, inadimplencia e indexadores antes de aportar.",
                brapi != null ? "Fundamentus/B3 + Brapi" : "Fundamentus/B3",
                LocalDate.now().toString(),
                missing
        );

        return evaluateFundamentalsToCatalog(fund, row.price(), null, nowIso);
    }

    private MarketCatalogItem evaluateFundamentalsToCatalog(
            AssetFundamentals fund,
            double livePrice,
            Double explicitPl,
            String nowIso
    ) {
        double priceVal = livePrice > 0 ? livePrice : fund.referencePrice();
        BigDecimal priceBd = scale2(priceVal);
        ThesisEvaluation eval = thesisEngine.evaluate(fund, priceBd);

        BigDecimal plBd = explicitPl != null
                ? scale2(explicitPl)
                : (fund.eps() != 0.0 && !fund.assetType().isFii() ? scale2(priceVal / fund.eps()) : null);
        BigDecimal pvpBd = eval.pvpRatio() != null && eval.pvpRatio().signum() > 0 ? eval.pvpRatio() : null;
        double dyPctVal = (fund.avgDividendPerShare() > 0 && priceVal > 0)
                ? (fund.avgDividendPerShare() / priceVal) * 100.0
                : fund.dividendYield12m() * 100.0;

        TipoAtivo tipoAtivo = TipoAtivo.classify(fund.ticker(), fund.assetType());
        BigDecimal roePct = fund.assetType().isFii() || fund.isMissing(AssetFundamentals.ROE)
                ? null : scale2(fund.roe() * 100.0);
        BigDecimal divEbitda = fund.assetType().isFii() || fund.financialSector() || fund.isMissing(AssetFundamentals.DIV_LIQ_EBITDA)
                ? null : scale2(fund.netDebtToEbitda());

        List<String> tags = fund.assetType().isGlobal()
                ? new ArrayList<>(GlobalAssetUniverse.tagsFor(fund.ticker()))
                : List.of();
        BigDecimal tetoApp = (!fund.assetType().isGlobal() && eval.applicableCeiling() != null && eval.applicableCeiling().signum() > 0)
                ? eval.applicableCeiling() : null;
        BigDecimal tetoBarsi = (!fund.assetType().isGlobal() && eval.tetoBarsi6() != null && eval.tetoBarsi6().signum() > 0)
                ? eval.tetoBarsi6() : null;
        BigDecimal tetoCdi = fund.assetType().isGlobal() ? null : eval.tetoAjustadoCdi();

        return new MarketCatalogItem(
                fund.ticker(),
                fund.name(),
                tipoAtivo,
                fund.assetType(),
                fund.sector(),
                false,
                priceBd,
                plBd,
                pvpBd,
                scale2(dyPctVal),
                roePct,
                divEbitda,
                scale2(fund.dailyLiquidity()),
                scale2(dyPctVal),
                tetoApp,
                tetoBarsi,
                tetoCdi,
                eval.cdiPct(),
                eval.safetyMarginPct(),
                eval.spreadOverNtnbPp(),
                eval.verdict(),
                eval.candivestScore(),
                eval.shortSummary(),
                eval.motivoIndisponibilidade(),
                eval.camposFaltantes(),
                fund.dataSource(),
                nowIso,
                fund.moeda(),
                tags
        );
    }

    private MarketCatalogItem buildFallbackEquityFromBrapi(
            MarketDataProvider.BrapiListRow br,
            TipoAtivo tipo,
            String nowIso,
            MacroRatesDto macro
    ) {
        double liq = br.volume() * br.close();
        return new MarketCatalogItem(
                br.ticker(), br.name(), tipo, AssetType.ACAO,
                br.sector().isBlank() ? "Acoes B3" : br.sector(),
                false, scale2(br.close()), null, null, BigDecimal.ZERO, null, null,
                scale2(liq), BigDecimal.ZERO, null, null, null, scale2(macro.cdiPct()),
                BigDecimal.ZERO, BigDecimal.ZERO, Verdict.INCONCLUSIVO, 0,
                "Cotacao Brapi carregada; indicadores fundamentalistas aguardam sincronizacao Fundamentus.",
                "Fundamentos pendentes na sincronizacao",
                List.of("LPA", "VPA", "ROE", "PAYOUT", "DIV_LIQ_EBITDA", "DIVIDENDOS"),
                "Brapi/B3", nowIso
        );
    }

    private MarketCatalogItem buildEtfItem(
            String ticker, String name, String sector, double price, double liquidity,
            double dyPct, String source, MacroRatesDto macro, String nowIso
    ) {
        boolean highLiq = liquidity >= 1_000_000.0 || CORE_ETFS.stream().anyMatch(e -> e.ticker().equals(ticker));
        int score = highLiq ? (dyPct >= 6.0 ? 80 : 74) : 62;
        Verdict verdict = highLiq ? Verdict.COMPRAR : Verdict.AGUARDAR;
        double estAnnualReturn = sector.contains("Selic")
                ? round2(macro.selicPct() * 0.85)
                : (sector.contains("IPCA") ? round2((macro.ipcaPct() + macro.ntnbRealPct()) * 0.85)
                : (dyPct > 0 ? dyPct : round2(macro.ntnbRealPct() + 3.0)));
        String summary = String.format(PT_BR,
                "ETF de indice (%s) com diversificacao automatica%s.",
                sector, highLiq ? " e boa liquidez na B3" : " (liquidez moderada)");
        return new MarketCatalogItem(
                ticker, name, TipoAtivo.ETF, AssetType.ACAO, sector, false,
                scale2(price), null, null, scale2(dyPct), null, null, scale2(liquidity),
                scale2(estAnnualReturn), null, null, null, scale2(macro.cdiPct()),
                BigDecimal.ZERO, scale2(estAnnualReturn - macro.ntnbRealPct()),
                verdict, score, summary,
                "ETF de indice nao usa Teto Barsi/Graham individual",
                List.of(), source, nowIso
        );
    }

    private void addFallbackEtfsIfMissing(Map<String, MarketCatalogItem> catalog, MacroRatesDto macro, String nowIso) {
        for (EtfReference ref : CORE_ETFS) {
            catalog.putIfAbsent(ref.ticker(), buildEtfItem(
                    ref.ticker(), ref.name(), ref.sector(), ref.fallbackPrice(),
                    5_000_000.0, ref.estDyPct(), "Referencia B3 ETF", macro, nowIso
            ));
        }
    }

    private MarketCatalogItem buildBdrItem(MarketDataProvider.BrapiListRow br, MacroRatesDto macro, String nowIso) {
        double liq = br.volume() * br.close();
        boolean highLiq = liq >= 500_000.0;
        int score = highLiq ? 72 : 58;
        Verdict verdict = highLiq ? Verdict.COMPRAR : Verdict.AGUARDAR;
        String sector = br.sector().isBlank() ? "BDR Internacional" : "BDR " + br.sector();
        String summary = highLiq
                ? "BDR com boa liquidez na B3 para diversificacao internacional em dolar."
                : "BDR listado na B3 com liquidez reduzida; avalie spread antes de operar.";
        return new MarketCatalogItem(
                br.ticker(), br.name(), TipoAtivo.BDR, AssetType.ACAO, sector, false,
                scale2(br.close()), null, null, BigDecimal.ZERO, null, null, scale2(liq),
                BigDecimal.ZERO, null, null, null, scale2(macro.cdiPct()),
                BigDecimal.ZERO, BigDecimal.ZERO, verdict, score, summary,
                "BDR internacional (avaliacao cambial e multiplos no mercado de origem)",
                List.of(), "Brapi/B3", nowIso
        );
    }

    private void addFixedIncomeAndFunds(Map<String, MarketCatalogItem> catalog, MacroRatesDto macro, String nowIso) {
        double selic = macro.selicPct();
        double cdi = macro.cdiPct();
        double ipca = macro.ipcaPct();
        double ntnb = macro.ntnbRealPct();

        // Tesouro Direto (IR regressivo 15% > 720d)
        putFixedIncome(catalog, "TESOURO-SELIC-2029", "Tesouro Selic 2029 (LFT)", TipoAtivo.TESOURO_SELIC,
                "Tesouro Direto", 150.00, (selic + 0.05) * 0.85, 84, Verdict.COMPRAR,
                String.format(PT_BR, "Liquidez diaria soberana: Selic (%.2f%%) + 0,05%% (%.2f%% a.a. liq. IR 15%%).", selic, (selic + 0.05) * 0.85),
                macro, nowIso);
        putFixedIncome(catalog, "TESOURO-SELIC-2031", "Tesouro Selic 2031 (LFT)", TipoAtivo.TESOURO_SELIC,
                "Tesouro Direto", 150.00, (selic + 0.10) * 0.85, 82, Verdict.COMPRAR,
                String.format(PT_BR, "Reserva de oportunidade soberana: Selic + 0,10%% (%.2f%% a.a. liq. IR 15%%).", (selic + 0.10) * 0.85),
                macro, nowIso);
        double ipcaPlusGross = ((1.0 + ipca / 100.0) * (1.0 + ntnb / 100.0) - 1.0) * 100.0;
        putFixedIncome(catalog, "TESOURO-IPCA-2035", "Tesouro IPCA+ 2035 (NTN-B)", TipoAtivo.TESOURO_SELIC,
                "Tesouro Direto", 250.00, ipcaPlusGross * 0.85, 83, Verdict.COMPRAR,
                String.format(PT_BR, "Protecao contra inflacao: IPCA (%.2f%%) + %.2f%% real (%.2f%% a.a. liq. est.).", ipca, ntnb, ipcaPlusGross * 0.85),
                macro, nowIso);
        putFixedIncome(catalog, "TESOURO-IPCA-2045", "Tesouro IPCA+ 2045 (NTN-B)", TipoAtivo.TESOURO_SELIC,
                "Tesouro Direto", 250.00, ipcaPlusGross * 0.85, 79, Verdict.COMPRAR,
                String.format(PT_BR, "Longo prazo com ganho real: IPCA + %.2f%% (atencao a marcacao a mercado).", ntnb),
                macro, nowIso);
        double preGross = selic + 0.45;
        putFixedIncome(catalog, "TESOURO-PRE-2029", "Tesouro Prefixado 2029 (LTN)", TipoAtivo.TESOURO_SELIC,
                "Tesouro Direto", 100.00, preGross * 0.85, 74, Verdict.COMPRAR,
                String.format(PT_BR, "Taxa travada em %.2f%% a.a. bruto (%.2f%% liq. IR 15%%) ate o vencimento.", preGross, preGross * 0.85),
                macro, nowIso);

        // Renda Fixa Bancaria (FGC / Isentos)
        putFixedIncome(catalog, "CDB-100-CDI", "CDB 100% CDI Liquidez Diaria", TipoAtivo.RENDA_FIXA,
                "Renda Fixa Bancaria", 100.00, cdi * 0.85, 76, Verdict.COMPRAR,
                String.format(PT_BR, "Caixa imediato com FGC: 100%% CDI (%.2f%% a.a. liq. IR 15%%).", cdi * 0.85),
                macro, nowIso);
        putFixedIncome(catalog, "CDB-110-CDI", "CDB 110% CDI Banco Medio (FGC)", TipoAtivo.RENDA_FIXA,
                "Renda Fixa Bancaria", 1000.00, (cdi * 1.10) * 0.85, 80, Verdict.COMPRAR,
                String.format(PT_BR, "110%% do CDI com cobertura FGC: %.2f%% a.a. liquido (IR 15%%).", (cdi * 1.10) * 0.85),
                macro, nowIso);
        putFixedIncome(catalog, "CDB-120-CDI", "CDB 120% CDI 2 Anos (FGC)", TipoAtivo.RENDA_FIXA,
                "Renda Fixa Bancaria", 1000.00, (cdi * 1.20) * 0.85, 83, Verdict.COMPRAR,
                String.format(PT_BR, "120%% do CDI no vencimento (FGC): %.2f%% a.a. liquido (IR 15%%).", (cdi * 1.20) * 0.85),
                macro, nowIso);
        putFixedIncome(catalog, "LCI-92-CDI", "LCI 92% CDI Isenta de IR (FGC)", TipoAtivo.RENDA_FIXA,
                "Renda Fixa Isenta", 1000.00, cdi * 0.92, 84, Verdict.COMPRAR,
                String.format(PT_BR, "Isenta de IR para PF: 92%% CDI = %.2f%% a.a. liquido (equiv. ~108%% CDI bruto).", cdi * 0.92),
                macro, nowIso);
        putFixedIncome(catalog, "LCA-95-CDI", "LCA 95% CDI Isenta de IR (FGC)", TipoAtivo.RENDA_FIXA,
                "Renda Fixa Isenta", 1000.00, cdi * 0.95, 85, Verdict.COMPRAR,
                String.format(PT_BR, "Isenta de IR para PF: 95%% CDI = %.2f%% a.a. liquido (equiv. ~112%% CDI bruto).", cdi * 0.95),
                macro, nowIso);
        double criNet = ((1.0 + ipca / 100.0) * 1.08 - 1.0) * 100.0;
        putFixedIncome(catalog, "CRI-IPCA-8", "CRI High Grade IPCA + 8,0% (Isento IR)", TipoAtivo.RENDA_FIXA,
                "Credito Privado Isento", 1000.00, criNet, 75, Verdict.AGUARDAR,
                String.format(PT_BR, "Isento de IR (sem FGC): %.2f%% a.a. liq. est.; exige analise de risco de credito.", criNet),
                macro, nowIso);

        // Fundos de Investimento
        putFixedIncome(catalog, "FUNDO-DI-ZERO", "Fundo DI Liquidez Diaria Taxa Zero", TipoAtivo.FUNDO,
                "Fundo Renda Fixa DI", 100.00, cdi * 0.85, 78, Verdict.COMPRAR,
                String.format(PT_BR, "Fundo referenciado DI taxa zero: ~100%% CDI (%.2f%% a.a. liq. IR 15%%).", cdi * 0.85),
                macro, nowIso);
        double credPrivNet = Math.max(0.0, (cdi * 1.08 - 0.40) * 0.85);
        putFixedIncome(catalog, "FUNDO-CRED-PRIV", "Fundo Renda Fixa Credito Privado", TipoAtivo.FUNDO,
                "Fundo Credito Privado", 100.00, credPrivNet, 76, Verdict.COMPRAR,
                String.format(PT_BR, "Alvo ~108%% CDI menos taxa adm 0,40%%: %.2f%% a.a. liq. (IR 15%%).", credPrivNet),
                macro, nowIso);
        double multiNet = Math.max(0.0, (cdi * 1.12 - 1.00) * 0.85);
        putFixedIncome(catalog, "FUNDO-MULTI-MACRO", "Fundo Multimercado Macro", TipoAtivo.FUNDO,
                "Fundo Multimercado", 100.00, multiNet, 68, Verdict.AGUARDAR,
                String.format(PT_BR, "Estrategia multimercado (alvo %.2f%% a.a. liq. apos taxa adm 1%%); maior volatilidade.", multiNet),
                macro, nowIso);
        double debIncNet = ((1.0 + ipca / 100.0) * 1.072 - 1.0) * 100.0;
        putFixedIncome(catalog, "FUNDO-DEB-INC", "Fundo Debentures Incentivadas (Isento IR)", TipoAtivo.FUNDO,
                "Fundo Infraestrutura Isento", 100.00, debIncNet, 81, Verdict.COMPRAR,
                String.format(PT_BR, "Infraestrutura isenta de IR para PF: IPCA + 7,2%% (%.2f%% a.a. liq. est.).", debIncNet),
                macro, nowIso);
    }

    private void putFixedIncome(
            Map<String, MarketCatalogItem> catalog,
            String ticker, String name, TipoAtivo tipo, String sector,
            double price, double netAnnualPct, int score, Verdict verdict,
            String summary, MacroRatesDto macro, String nowIso
    ) {
        double safeNet = Math.max(0.0, netAnnualPct);
        double realReturn = ((1.0 + safeNet / 100.0) / (1.0 + macro.ipcaPct() / 100.0) - 1.0) * 100.0;
        catalog.put(ticker, new MarketCatalogItem(
                ticker, name, tipo, AssetType.ACAO, sector, false,
                scale2(price), null, null, scale2(safeNet), null, null,
                scale2(100_000_000.0), scale2(safeNet),
                null, null, null, scale2(macro.cdiPct()),
                scale2(realReturn), scale2(realReturn - macro.ntnbRealPct()),
                verdict, score, summary,
                "Produto de Renda Fixa/Fundo avaliado por rentabilidade liquida anual vs CDI/IPCA",
                List.of(), "BCB SGS (Selic/CDI/IPCA)", nowIso
        ));
    }

    private <T> List<T> safeGet(CompletableFuture<List<T>> future, long timeoutSec, List<String> avisos, String label) {
        try {
            List<T> res = future.get(timeoutSec, TimeUnit.SECONDS);
            if (res == null || res.isEmpty()) {
                avisos.add(label + ": sem retorno ou indisponivel no momento.");
                return List.of();
            }
            return res;
        } catch (Exception e) {
            avisos.add(label + ": timeout/erro de conexao (" + e.getClass().getSimpleName() + ").");
            return List.of();
        }
    }

    public static EnumSet<TipoAtivo> parseTiposAtivo(List<String> rawList) {
        EnumSet<TipoAtivo> tipos = EnumSet.noneOf(TipoAtivo.class);
        boolean todos = rawList == null || rawList.isEmpty();
        if (!todos) {
            for (String raw : rawList) {
                if (raw == null) continue;
                for (String part : raw.split(",")) {
                    String t = part.trim().toUpperCase(Locale.ROOT);
                    if (t.isEmpty()) continue;
                    if (t.equals("TODOS")) {
                        todos = true;
                        continue;
                    }
                    try {
                        tipos.add(TipoAtivo.valueOf(t));
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException(
                                "tiposAtivo invalido: " + t + " (use TODOS, ACAO, FII, ETF, BDR, TESOURO_SELIC, RENDA_FIXA, FUNDO ou GLOBAL).");
                    }
                }
            }
            if (tipos.isEmpty()) todos = true;
        }
        return todos ? EnumSet.allOf(TipoAtivo.class) : tipos;
    }

    public static EnumSet<Verdict> parseVerdicts(List<String> rawList) {
        EnumSet<Verdict> verdicts = EnumSet.noneOf(Verdict.class);
        boolean todos = rawList == null || rawList.isEmpty();
        if (!todos) {
            for (String raw : rawList) {
                if (raw == null) continue;
                for (String part : raw.split(",")) {
                    String v = part.trim().toUpperCase(Locale.ROOT);
                    if (v.isEmpty()) continue;
                    if (v.equals("TODOS")) {
                        todos = true;
                        continue;
                    }
                    try {
                        verdicts.add(Verdict.valueOf(v));
                    } catch (IllegalArgumentException e) {
                        throw new IllegalArgumentException(
                                "vereditos invalido: " + v + " (use TODOS, COMPRAR, AGUARDAR, CARO, EVITAR ou INCONCLUSIVO).");
                    }
                }
            }
            if (verdicts.isEmpty()) todos = true;
        }
        return todos ? EnumSet.allOf(Verdict.class) : verdicts;
    }

    private Set<String> findOwnedTickers() {
        long userId = UserContextHolder.getUserIdOrDefault(1L);
        return positionCalculator.consolidate(tradeRepository.findAllOrderedByUser(userId))
                .stream()
                .map(PortfolioPosition::ticker)
                .collect(Collectors.toSet());
    }

    private static BigDecimal scale2(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return BigDecimal.ZERO;
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private static double round2(double v) {
        return scale2(v).doubleValue();
    }
}
