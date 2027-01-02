package com.candivest.application;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetDetailResponse;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.HistoryPeriod;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.domain.model.PortfolioTransaction;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.TipoAtivo;
import com.candivest.domain.model.TradeRecord;
import com.candivest.domain.service.PositionCalculator;
import com.candivest.domain.service.SmartContributionAllocator;
import com.candivest.domain.service.ThesisEngine;
import com.candivest.infrastructure.csv.B3CsvImporter;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.market.GlobalAssetUniverse;
import com.candivest.infrastructure.market.MarketDataProvider;
import com.candivest.infrastructure.persistence.DatabaseMigrationService;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.MarketCatalogRepository;
import com.candivest.infrastructure.persistence.PortfolioTransactionRepository;
import com.candivest.infrastructure.persistence.RedFlagRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.candivest.infrastructure.security.UserContextHolder;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class PortfolioService {

    private static final Logger log = LoggerFactory.getLogger(PortfolioService.class);

    private final DatabaseMigrationService migrationService;
    private final TradeRepository tradeRepository;
    private final PortfolioTransactionRepository txRepository;
    private final FundamentalRepository fundamentalRepository;
    private final MarketCatalogRepository marketCatalogRepository;
    private final RedFlagRepository redFlagRepository;
    private final B3CsvImporter csvImporter;
    private final PositionCalculator positionCalculator;
    private final MarketDataProvider marketDataProvider;
    private final FxRateService fxRateService;
    private final ThesisEngine thesisEngine;
    private final SmartContributionAllocator allocator;
    private final ThesisConfig config;
    private final ObjectMapper objectMapper;
    private final Resource seedCsv;
    private final Resource seedFundamentals;

    public PortfolioService(
            DatabaseMigrationService migrationService,
            TradeRepository tradeRepository,
            PortfolioTransactionRepository txRepository,
            FundamentalRepository fundamentalRepository,
            MarketCatalogRepository marketCatalogRepository,
            RedFlagRepository redFlagRepository,
            B3CsvImporter csvImporter,
            PositionCalculator positionCalculator,
            MarketDataProvider marketDataProvider,
            FxRateService fxRateService,
            ThesisEngine thesisEngine,
            SmartContributionAllocator allocator,
            ThesisConfig config,
            ObjectMapper objectMapper,
            @Value("${candivest.seed.csv-resource}") Resource seedCsv,
            @Value("${candivest.seed.fundamentals-resource}") Resource seedFundamentals
    ) {
        this.migrationService = migrationService;
        this.tradeRepository = tradeRepository;
        this.txRepository = txRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.marketCatalogRepository = marketCatalogRepository;
        this.redFlagRepository = redFlagRepository;
        this.csvImporter = csvImporter;
        this.positionCalculator = positionCalculator;
        this.marketDataProvider = marketDataProvider;
        this.fxRateService = fxRateService;
        this.thesisEngine = thesisEngine;
        this.allocator = allocator;
        this.config = config;
        this.objectMapper = objectMapper;
        this.seedCsv = seedCsv;
        this.seedFundamentals = seedFundamentals;
    }

    public record QuickAddRequest(
            String ticker,
            BigDecimal quantity,
            BigDecimal averagePrice,
            boolean replacePosition
    ) {}

    public record QuickAddResult(
            String ticker,
            String name,
            AssetType assetType,
            String sector,
            BigDecimal quantity,
            BigDecimal averagePrice,
            BigDecimal currentPrice,
            String quoteProvider,
            BigDecimal dividendYield12mPct,
            String verdict,
            int candivestScore,
            String message
    ) {}

    public record ConfirmImportRequest(
            String sourceName,
            List<TradeRecord> items
    ) {}

    public record DividendSimulationRequest(
            BigDecimal aporteMensal,
            Integer horizonteAnos,
            Double dyAnualPct,
            Boolean reinvestirDividendos,
            Double ntnbRealPct,
            Double bazinPisoPct,
            BigDecimal rendaMensalAlvo
    ) {}

    public record DividendSimulationYear(
            int ano,
            BigDecimal patrimonio,
            BigDecimal totalAportado,
            BigDecimal rendaMensalEstimada,
            BigDecimal rendaAnualEstimada
    ) {}

    public record DividendSimulationResponse(
            String moeda,
            BigDecimal patrimonioInicial,
            BigDecimal patrimonioFinal,
            BigDecimal totalAportado,
            BigDecimal dividendosAcumulados,
            BigDecimal rendaMensalInicial,
            BigDecimal rendaAnualInicial,
            BigDecimal rendaMensalFinal,
            BigDecimal rendaAnualFinal,
            BigDecimal dyAnualUtilizadoPct,
            BigDecimal aporteMensal,
            int horizonteAnos,
            boolean reinvestirDividendos,
            double ntnbRealPct,
            double bazinPisoPct,
            BigDecimal rendaMensalAlvo,
            Integer mesesParaRendaAlvo,
            List<DividendSimulationYear> evolucaoAnual
    ) {}

    @PostConstruct
    void seedOnFirstBoot() {
        try {
            migrationService.ensureInitialized();
            if (fundamentalRepository.count() == 0 && seedFundamentals.exists()) {
                try (InputStream in = seedFundamentals.getInputStream()) {
                    List<AssetFundamentals> items = objectMapper.readValue(in, new TypeReference<>() {});
                    fundamentalRepository.upsertAll(items);
                }
            }
            if (tradeRepository.countAll() == 0 && seedCsv.exists()) {
                long defaultUserId = migrationService.resolveDefaultUserId();
                try (InputStream in = seedCsv.getInputStream()) {
                    tradeRepository.saveAllIgnoreDuplicates(defaultUserId, csvImporter.parse(in, "SEED_B3_CSV"));
                }
            }
            migrationService.backfillPortfolioTransactionsIfEmpty();
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao carregar dados iniciais do Candivest.", e);
        }
    }

    private long currentUserId() {
        return UserContextHolder.getUserIdOrDefault(1L);
    }

    public QuickAddResult quickAddAsset(QuickAddRequest request) {
        if (request == null) {
            throw new IllegalArgumentException("Informe os dados do ativo (ticker, quantidade e preco medio).");
        }
        return quickAddAsset(request.ticker(), request.quantity(), request.averagePrice(), null, request.replacePosition());
    }

    public QuickAddResult quickAddAsset(
            String rawTicker,
            BigDecimal quantity,
            BigDecimal averagePrice,
            String rawAssetType,
            boolean replacePosition
    ) {
        String ticker = validateTicker(rawTicker);
        if (quantity == null || quantity.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("A quantidade deve ser maior que zero.");
        }
        if (averagePrice == null || averagePrice.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Informe o preco medio pago por acao/cota maior que zero.");
        }

        BigDecimal qty = quantity.setScale(2, RoundingMode.HALF_UP);
        BigDecimal avgPrice = averagePrice.setScale(2, RoundingMode.HALF_UP);

        AssetFundamentals fund = ensureFundamentalsForTicker(ticker, avgPrice);
        AssetType resolvedType = resolveOptionalAssetType(rawAssetType, fund.assetType());
        TradeRecord trade = new TradeRecord(
                LocalDate.now(),
                ticker,
                resolvedType,
                OperationType.COMPRA,
                qty,
                avgPrice,
                BigDecimal.ZERO,
                "CADASTRO_RAPIDO",
                fund.moeda()
        );

        long userId = currentUserId();
        if (replacePosition) {
            tradeRepository.replaceTickerPosition(userId, trade);
        } else {
            int inserted = tradeRepository.saveAllIgnoreDuplicates(userId, List.of(trade));
            if (inserted == 0) {
                // Caso ja exista compra identica hoje, atualiza a posicao consolidada com a soma das quantidades.
                Optional<PortfolioPosition> existingPos = findUserPosition(userId, ticker);
                if (existingPos.isPresent()) {
                    PortfolioPosition p = existingPos.get();
                    BigDecimal newQty = p.quantity().add(qty);
                    BigDecimal newTotal = p.totalInvested().add(qty.multiply(avgPrice));
                    BigDecimal newAvg = newTotal.divide(newQty, 2, RoundingMode.HALF_UP);
                    tradeRepository.replaceTickerPosition(userId, new TradeRecord(
                            LocalDate.now(), ticker, resolvedType, OperationType.COMPRA,
                            newQty, newAvg, BigDecimal.ZERO, "CADASTRO_RAPIDO", fund.moeda()
                    ));
                }
            }
        }
        txRepository.insert(userId, new PortfolioTransaction(
                null, ticker, OperationType.COMPRA, TipoAtivo.classify(ticker, resolvedType),
                fund.moeda(), qty, avgPrice, BigDecimal.ZERO, LocalDate.now(),
                replacePosition ? "Atualizacao de posicao" : "Cadastro rapido",
                qty.multiply(avgPrice).setScale(2, RoundingMode.HALF_UP)
        ));

        AssetDetailResponse detail = getAssetDetail(ticker).orElseThrow();
        String msg = String.format(
                "%s %s na carteira! Cotacao atual R$ %s (%s) · Veredito %s (Nota %d/100).",
                detail.ticker(),
                replacePosition ? "atualizado" : "adicionado",
                detail.currentPrice().toPlainString().replace('.', ','),
                detail.quoteProvider(),
                detail.evaluation().verdict().name(),
                detail.evaluation().candivestScore()
        );

        return new QuickAddResult(
                detail.ticker(),
                detail.name(),
                detail.assetType(),
                detail.sector(),
                detail.quantity(),
                detail.averagePrice(),
                detail.currentPrice(),
                detail.quoteProvider(),
                detail.dividendYield12mPct(),
                detail.evaluation().verdict().name(),
                detail.evaluation().candivestScore(),
                msg
        );
    }

    public Optional<QuickAddResult> updateAssetPosition(
            String rawTicker,
            BigDecimal quantity,
            BigDecimal averagePrice,
            String rawAssetType
    ) {
        String ticker = validateTicker(rawTicker);
        if (quantity == null && averagePrice == null && (rawAssetType == null || rawAssetType.isBlank())) {
            throw new IllegalArgumentException("Informe ao menos quantidade, precoMedio ou tipoAtivo para atualizar.");
        }
        long userId = currentUserId();
        Optional<PortfolioPosition> existingOpt = findUserPosition(userId, ticker);
        if (existingOpt.isEmpty()) {
            return Optional.empty();
        }
        PortfolioPosition existing = existingOpt.get();
        BigDecimal effectiveQty = quantity != null ? quantity : existing.quantity();
        BigDecimal effectiveAvg = averagePrice != null ? averagePrice : existing.averagePrice();
        return Optional.of(quickAddAsset(ticker, effectiveQty, effectiveAvg, rawAssetType, true));
    }

    public Optional<Map<String, Object>> removeAssetPosition(String rawTicker) {
        String ticker = validateTicker(rawTicker);
        long userId = currentUserId();
        int removedTrades = tradeRepository.deleteTickerPosition(userId, ticker);
        int removedTx = txRepository.deleteByUserAndTicker(userId, ticker);
        if (removedTrades == 0 && removedTx == 0) {
            return Optional.empty();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "OK");
        result.put("ticker", ticker);
        result.put("removedTrades", removedTrades);
        result.put("removedTransactions", removedTx);
        result.put("message", "Ativo " + ticker + " removido da carteira com sucesso.");
        return Optional.of(result);
    }

    private Optional<PortfolioPosition> findUserPosition(long userId, String ticker) {
        return positionCalculator.consolidate(tradeRepository.findAllOrderedByUser(userId))
                .stream()
                .filter(p -> p.ticker().equals(ticker))
                .findFirst();
    }

    private static String validateTicker(String rawTicker) {
        String ticker = B3MarketDataClient.normalizeTicker(rawTicker);
        if (ticker.isBlank() || (!B3MarketDataClient.isB3Ticker(ticker) && !B3MarketDataClient.isGlobalTicker(ticker))) {
            throw new IllegalArgumentException("Informe um codigo B3 ou Global valido (ex: PETR4, ITUB4, MXRF11, AAPL, VOO).");
        }
        return ticker;
    }

    private static AssetType resolveOptionalAssetType(String rawAssetType, AssetType fallback) {
        if (rawAssetType == null || rawAssetType.isBlank()) {
            return fallback;
        }
        String norm = rawAssetType.trim().toUpperCase(Locale.ROOT);
        return switch (norm) {
            case "ACAO", "FII_TIJOLO", "FII_PAPEL", "STOCK_US", "ETF_US", "REIT_US" -> AssetType.valueOf(norm);
            case "FII" -> fallback.isFii() ? fallback : AssetType.FII_TIJOLO;
            case "GLOBAL" -> fallback.isGlobal() ? fallback : AssetType.STOCK_US;
            case "ETF", "BDR" -> AssetType.ACAO;
            default -> throw new IllegalArgumentException(
                    "Tipo de ativo invalido: '" + rawAssetType
                            + "'. Use ACAO, FII, FII_TIJOLO, FII_PAPEL, BDR, ETF, STOCK_US, ETF_US, REIT_US ou GLOBAL."
            );
        };
    }

    public B3CsvImporter.SmartImportPreview previewImport(byte[] fileBytes, String filename) {
        B3CsvImporter.SmartImportPreview preview = csvImporter.parseSmart(fileBytes, filename);
        if (preview.items().isEmpty()) {
            throw new IllegalArgumentException(
                    "Nenhum lancamento valido de Acoes ou FIIs foi encontrado. Verifique se o arquivo possui colunas de Ativo/Ticker, Quantidade e Preco."
            );
        }
        return preview;
    }

    public int confirmImport(ConfirmImportRequest request) {
        if (request == null || request.items() == null || request.items().isEmpty()) {
            throw new IllegalArgumentException("Nenhum lancamento selecionado para importacao.");
        }
        String source = (request.sourceName() == null || request.sourceName().isBlank())
                ? "IMPORT_SMART"
                : request.sourceName().trim();

        Map<String, AssetFundamentals> existingMap = fundamentalRepository.findAllAsMap();
        List<TradeRecord> normalized = new ArrayList<>();
        Set<String> seenNewTickers = new LinkedHashSet<>();

        for (TradeRecord item : request.items()) {
            String ticker = B3MarketDataClient.normalizeTicker(item.ticker());
            if (ticker.isBlank() || item.quantity() == null || item.quantity().compareTo(BigDecimal.ZERO) <= 0) {
                continue;
            }
            BigDecimal price = item.unitPrice() == null ? BigDecimal.ZERO : item.unitPrice().max(BigDecimal.ZERO);
            BigDecimal fees = item.fees() == null ? BigDecimal.ZERO : item.fees().max(BigDecimal.ZERO);

            if (!existingMap.containsKey(ticker) && seenNewTickers.add(ticker)) {
                ensureFundamentalsForTicker(ticker, price);
            }

            AssetFundamentals fund = fundamentalRepository.findAllAsMap().get(ticker);
            AssetType resolvedType = item.assetType() != null
                    ? item.assetType()
                    : (fund != null ? fund.assetType() : B3MarketDataClient.classifyAssetType(ticker, ticker));

            normalized.add(new TradeRecord(
                    item.tradeDate() != null ? item.tradeDate() : LocalDate.now(),
                    ticker,
                    resolvedType,
                    item.operationType() != null ? item.operationType() : OperationType.COMPRA,
                    item.quantity(),
                    price,
                    fees,
                    source
            ));
        }

        return tradeRepository.saveAllIgnoreDuplicates(currentUserId(), normalized);
    }

    public int importCsv(InputStream inputStream, String filename) {
        List<TradeRecord> parsed = csvImporter.parse(inputStream, filename == null ? "UPLOAD_CSV" : filename);
        return confirmImport(new ConfirmImportRequest(filename == null ? "UPLOAD_CSV" : filename, parsed));
    }

    AssetFundamentals ensureFundamentalsForTicker(String ticker, BigDecimal fallbackPrice) {
        Map<String, AssetFundamentals> map = fundamentalRepository.findAllAsMap();
        AssetFundamentals existing = map.get(ticker);
        if (existing != null) {
            return existing;
        }

        Optional<AssetFundamentals> live = marketDataProvider.fetchLiveFundamentals(ticker);
        if (live.isPresent()) {
            fundamentalRepository.upsertAll(List.of(live.get()));
            return live.get();
        }

        double refPrice = fallbackPrice != null && fallbackPrice.doubleValue() > 0
                ? fallbackPrice.doubleValue()
                : 10.0;
        MarketDataProvider.Quote quote = marketDataProvider.getQuote(ticker, refPrice);
        double resolvedPrice = quote.price().doubleValue() > 0 ? quote.price().doubleValue() : refPrice;

        AssetType type = B3MarketDataClient.classifyAssetType(ticker, ticker);
        boolean isGlobal = type.isGlobal();
        boolean isFinancial = B3MarketDataClient.detectFinancialSector(ticker, ticker);
        boolean isCyclical = B3MarketDataClient.detectCyclical(ticker, ticker);
        String sector = isGlobal ? "US Equity" : B3MarketDataClient.inferSectorLabel(type, isFinancial, isCyclical);

        AssetFundamentals offlineCreated = new AssetFundamentals(
                ticker,
                ticker,
                type,
                sector,
                isFinancial,
                isCyclical,
                true,
                resolvedPrice,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                0.0,
                false,
                false,
                false,
                false,
                0,
                0.0,
                5_000_000.0,
                0.0,
                0.10,
                0.12,
                "Ativo cadastrado automaticamente na carteira. Conecte mercado ao vivo ou envie PDF para enriquecer multiplos.",
                "Dados fundamentalistas completos aguardam sincronizacao com mercado ou relatorio gerencial.",
                isGlobal ? "Cadastro Rapido Global" : "Cadastro Rapido B3",
                LocalDate.now().toString(),
                Set.of(AssetFundamentals.LPA, AssetFundamentals.VPA, AssetFundamentals.ROE, AssetFundamentals.PAYOUT,
                        AssetFundamentals.DIV_LIQ_EBITDA, AssetFundamentals.DIVIDENDOS),
                isGlobal ? "USD" : "BRL"
        );
        fundamentalRepository.upsertAll(List.of(offlineCreated));
        return offlineCreated;
    }

    public List<Map<String, Object>> getSqlAuditInsights() {
        return tradeRepository.queryAuditByTicker(currentUserId());
    }

    // Avalia qualquer ativo (B3 ou Global) aplicando o ThesisEngine e filtrando historico 5 anos no SQLite pelo periodo.
    public Optional<AssetDetailResponse> getAssetDetail(String rawTicker) {
        return getAssetDetail(rawTicker, "1A");
    }

    public Optional<AssetDetailResponse> getAssetDetail(String rawTicker, String periodo) {
        HistoryPeriod hp;
        try {
            hp = HistoryPeriod.parse(periodo);
        } catch (IllegalArgumentException e) {
            hp = HistoryPeriod.A1;
        }
        String rawUpper = rawTicker == null ? "" : rawTicker.trim().toUpperCase();
        String ticker = B3MarketDataClient.normalizeTicker(rawTicker);
        if (ticker.isBlank() && rawUpper.isBlank()) {
            return Optional.empty();
        }
        if (ticker.isBlank()) {
            ticker = rawUpper;
        }

        Map<String, PortfolioPosition> positionsByTicker = positionCalculator
                .consolidate(tradeRepository.findAllOrderedByUser(currentUserId()))
                .stream()
                .collect(Collectors.toMap(PortfolioPosition::ticker, Function.identity()));

        Map<String, AssetFundamentals> localFundamentals = fundamentalRepository.findAllAsMap();
        PortfolioPosition pos = positionsByTicker.getOrDefault(ticker, positionsByTicker.get(rawUpper));
        AssetFundamentals fund = resolveOrRefreshFundamentals(
                ticker, rawUpper, localFundamentals.getOrDefault(ticker, localFundamentals.get(rawUpper))
        );

        if (fund == null) {
            Optional<com.candivest.domain.model.MarketCatalogItem> catOpt = marketCatalogRepository.findByTicker(rawUpper);
            if (catOpt.isEmpty()) {
                catOpt = marketCatalogRepository.findByTicker(ticker);
            }
            if (catOpt.isPresent()) {
                return Optional.of(buildDetailFromCatalogItem(catOpt.get(), pos, hp.code()));
            }
            if (pos == null) {
                return Optional.empty();
            }
            fund = fallbackFundamentals(pos);
        }

        fund = normalizeMisclassifiedStock(fund);

        BigDecimal fallbackPrice = BigDecimal.valueOf(Math.max(0.0, fund.referencePrice())).setScale(2, RoundingMode.HALF_UP);
        MarketDataProvider.Quote quote;
        try {
            quote = marketDataProvider.getQuote(fund.ticker(), fund.referencePrice());
        } catch (RuntimeException e) {
            log.debug("Falha ao buscar cotacao ao vivo de {}; usando preco de referencia: {}", fund.ticker(), e.getMessage());
            quote = new MarketDataProvider.Quote(fallbackPrice, fund.dataSource(), java.time.Instant.now().toString());
        }
        BigDecimal price = (quote != null && quote.price() != null && quote.price().compareTo(BigDecimal.ZERO) > 0)
                ? quote.price()
                : fallbackPrice;
        String quoteProvider = (quote != null && quote.provider() != null && !quote.provider().isBlank())
                ? quote.provider()
                : fund.dataSource();

        MarketDataProvider.AssetHistory history;
        try {
            history = marketDataProvider.getHistory(
                    fund.ticker(), hp.code(), price.doubleValue(), fund.avgDividendPerShare()
            );
        } catch (RuntimeException e) {
            log.debug("Falha ao buscar historico de {} ({}): {}", fund.ticker(), hp.code(), e.getMessage());
            history = new MarketDataProvider.AssetHistory(List.of(), List.of(), price, BigDecimal.ZERO, fund.name());
        }

        ThesisEvaluation evaluation = thesisEngine.evaluate(fund, price);

        boolean inPortfolio = pos != null;
        BigDecimal qty = inPortfolio ? pos.quantity() : BigDecimal.ZERO;
        BigDecimal avgPrice = inPortfolio ? pos.averagePrice() : BigDecimal.ZERO;
        BigDecimal currentVal = inPortfolio ? qty.multiply(price).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal yocPct = calculateYocPct(fund.avgDividendPerShare(), avgPrice);

        double dyPct = fund.dividendYield12m() > 0
                ? fund.dividendYield12m() * 100.0
                : (price.doubleValue() > 0 ? (fund.avgDividendPerShare() / price.doubleValue()) * 100.0 : 0.0);

        BigDecimal plBd = (fund.eps() != 0.0 && !fund.assetType().isFii() && fund.assetType() != AssetType.ETF_US)
                ? scale2(price.doubleValue() / fund.eps())
                : null;
        BigDecimal fxUsdBrl = fxRateService.getUsdBrlRate().rate();
        BigDecimal usT10y = scale2(com.candivest.domain.rule.ValuationRule.DEFAULT_TREASURY_10Y * 100.0);

        return Optional.of(new AssetDetailResponse(
                fund.ticker(),
                fund.name(),
                fund.assetType(),
                fund.sector(),
                inPortfolio,
                qty,
                avgPrice,
                price,
                quoteProvider,
                currentVal,
                yocPct,
                scale2(dyPct),
                fund.isMissing(AssetFundamentals.ROE) ? null : scale2(fund.roe() * 100.0),
                fund.isMissing(AssetFundamentals.DIV_LIQ_EBITDA) ? null : scale2(fund.netDebtToEbitda()),
                scale2(fund.dailyLiquidity()),
                scale2(fund.vacancyRate() * 100.0),
                fund.isMissing(AssetFundamentals.PAYOUT) ? null : scale2(fund.payoutRatio() * 100.0),
                fund.catalysts() == null ? "" : fund.catalysts(),
                fund.risks() == null ? "" : fund.risks(),
                fund.dataSource(),
                evaluation,
                redFlagRepository.findByTicker(fund.ticker()).orElse(null),
                history != null && history.prices() != null ? history.prices() : List.of(),
                history != null && history.dividends() != null ? history.dividends() : List.of(),
                fund.dataSource(),
                evaluation.cdiPct(),
                evaluation.tetoAjustadoCdi(),
                evaluation.motivoIndisponibilidade(),
                fund.moeda(),
                hp.code(),
                plBd,
                fxUsdBrl,
                usT10y
        ));
    }

    private AssetFundamentals resolveOrRefreshFundamentals(
            String ticker,
            String rawUpper,
            AssetFundamentals existing
    ) {
        AssetFundamentals fund = existing;
        if (fund != null && !fund.applicableMissing().isEmpty()) {
            try {
                Optional<AssetFundamentals> refreshed = marketDataProvider.fetchLiveFundamentals(ticker);
                if (refreshed.isPresent()
                        && refreshed.get().applicableMissing().size() < fund.applicableMissing().size()) {
                    fundamentalRepository.upsertAll(List.of(refreshed.get()));
                    return refreshed.get();
                }
            } catch (RuntimeException e) {
                log.debug("Falha ao atualizar fundamentos parciais de {}: {}", ticker, e.getMessage());
            }
            return fund;
        }

        if (fund != null) {
            return fund;
        }

        Optional<AssetFundamentals> liveFund = Optional.empty();
        try {
            liveFund = marketDataProvider.fetchLiveFundamentals(ticker);
        } catch (RuntimeException e) {
            log.debug("Falha ao buscar fundamentos ao vivo de {}: {}", ticker, e.getMessage());
        }
        if (liveFund.isPresent()) {
            fundamentalRepository.upsertAll(List.of(liveFund.get()));
            return liveFund.get();
        }

        Optional<GlobalAssetUniverse.GlobalSeed> globalSeed = GlobalAssetUniverse.find(ticker);
        if (globalSeed.isEmpty() && !rawUpper.equals(ticker)) {
            globalSeed = GlobalAssetUniverse.find(rawUpper);
        }
        if (globalSeed.isPresent()) {
            AssetFundamentals seeded = globalSeed.get().toFundamentals("Global Universe (snapshot)");
            fundamentalRepository.upsertAll(List.of(seeded));
            return seeded;
        }
        return null;
    }

    private AssetFundamentals normalizeMisclassifiedStock(AssetFundamentals fund) {
        if (fund == null || fund.assetType() == null || !fund.assetType().isFii()
                || !B3MarketDataClient.isB3StockTicker(fund.ticker())) {
            return fund;
        }
        AssetFundamentals corrected = new AssetFundamentals(
                fund.ticker(), fund.name(), AssetType.ACAO, fund.sector(),
                fund.financialSector(), fund.cyclical(), fund.understandsBusiness(),
                fund.referencePrice(), fund.bookValuePerShare(), fund.eps(),
                fund.avgDividendPerShare(), fund.dividendYield12m(), fund.roe(), fund.roe5yAvg(),
                fund.netDebtToEbitda(), fund.currentRatio(), fund.payoutRatio(),
                fund.payoutAbove100TwoYears(), fund.lossInTwoOfLastThreeYears(),
                fund.negativeOcfWithPositiveProfit(), fund.recurringDilution(),
                fund.piotroskiScore(), fund.altmanZDoublePrime(), fund.dailyLiquidity(),
                0.0, 0.0, fund.targetWeight(), fund.catalysts(), fund.risks(),
                fund.dataSource(), fund.updatedAt(), fund.missingFields(), fund.moeda()
        );
        try {
            fundamentalRepository.upsertAll(List.of(corrected));
        } catch (RuntimeException e) {
            log.debug("Falha ao persistir correcao de tipo para {}: {}", corrected.ticker(), e.getMessage());
        }
        return corrected;
    }

    private AssetDetailResponse buildDetailFromCatalogItem(
            com.candivest.domain.model.MarketCatalogItem item,
            PortfolioPosition pos,
            String periodoCode
    ) {
        boolean inPortfolio = pos != null;
        BigDecimal qty = inPortfolio ? pos.quantity() : BigDecimal.ZERO;
        BigDecimal avgPrice = inPortfolio ? pos.averagePrice() : BigDecimal.ZERO;
        BigDecimal price = item.price() != null ? item.price() : BigDecimal.ZERO;
        BigDecimal currentVal = inPortfolio ? qty.multiply(price).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        List<com.candivest.domain.model.PricePoint> prices = List.of();
        List<com.candivest.domain.model.DividendPoint> divs = List.of();
        if (price.signum() > 0 && item.tipoAtivo() != TipoAtivo.TESOURO_SELIC
                && item.tipoAtivo() != TipoAtivo.RENDA_FIXA && item.tipoAtivo() != TipoAtivo.FUNDO) {
            try {
                double estAnnualDiv = item.dyPct() != null ? price.doubleValue() * (item.dyPct().doubleValue() / 100.0) : 0.0;
                MarketDataProvider.AssetHistory history = marketDataProvider.getHistory(
                        item.ticker(), periodoCode, price.doubleValue(), estAnnualDiv
                );
                if (history != null) {
                    if (history.prices() != null) prices = history.prices();
                    if (history.dividends() != null) divs = history.dividends();
                }
            } catch (Exception ignored) {
            }
        }
        ThesisEvaluation eval = new ThesisEvaluation(
                item.verdict(),
                item.score(),
                item.verdict() == com.candivest.domain.model.Verdict.EVITAR,
                item.tetoBarsi6() != null ? item.tetoBarsi6() : BigDecimal.ZERO,
                item.tetoAplicavel() != null ? item.tetoAplicavel() : BigDecimal.ZERO,
                BigDecimal.ZERO,
                item.tetoAplicavel() != null ? item.tetoAplicavel() : BigDecimal.ZERO,
                item.margemSegurancaPct() != null ? item.margemSegurancaPct() : BigDecimal.ZERO,
                item.pvp() != null ? item.pvp() : BigDecimal.ZERO,
                item.spreadNtnbPp() != null ? item.spreadNtnbPp() : BigDecimal.ZERO,
                item.shortSummary() == null ? "" : item.shortSummary(),
                item.shortSummary() == null ? "" : item.shortSummary(),
                List.of(),
                item.tetoBarsi6(),
                item.tetoAjustadoCdi(),
                item.cdiPct(),
                item.verdict().name(),
                item.camposFaltantes(),
                item.motivoIndisponibilidade()
        );
        BigDecimal fxUsdBrl = fxRateService.getUsdBrlRate().rate();
        BigDecimal usT10y = scale2(com.candivest.domain.rule.ValuationRule.DEFAULT_TREASURY_10Y * 100.0);
        return new AssetDetailResponse(
                item.ticker(),
                item.name(),
                item.assetType(),
                item.sector(),
                inPortfolio,
                qty,
                avgPrice,
                price,
                item.fonteDados(),
                currentVal,
                BigDecimal.ZERO,
                item.dyPct() != null ? item.dyPct() : BigDecimal.ZERO,
                item.roePct(),
                item.divLiqEbitda(),
                item.liquidezDiaria() != null ? item.liquidezDiaria() : BigDecimal.ZERO,
                BigDecimal.ZERO,
                null,
                item.shortSummary() == null ? "" : item.shortSummary(),
                item.motivoIndisponibilidade() != null ? item.motivoIndisponibilidade() : "Avalie riscos da classe antes de investir.",
                item.fonteDados(),
                eval,
                null,
                prices,
                divs,
                item.fonteDados(),
                item.cdiPct(),
                item.tetoAjustadoCdi(),
                item.motivoIndisponibilidade(),
                item.moeda(),
                periodoCode,
                item.pl(),
                fxUsdBrl,
                usT10y
        );
    }

    public PortfolioSummary getConsolidatedPortfolio(BigDecimal monthlyContribution) {
        return buildPortfolioSummary(monthlyContribution, this.config, "BRL");
    }

    public PortfolioSummary getConsolidatedPortfolio(BigDecimal monthlyContribution, String moeda) {
        return buildPortfolioSummary(monthlyContribution, this.config, fxRateService.normalizeCurrency(moeda));
    }

    // Simula cenarios ("E se a NTN-B cair para 6,5% e eu aportar R$ 1.500?") usando 100% o motor Java real.
    public PortfolioSummary simulateScenario(Double ntnbRealPct, BigDecimal monthlyContribution, Double bazinFloorPct) {
        double ntnb = ntnbRealPct != null && ntnbRealPct > 0 ? ntnbRealPct / 100.0 : config.macro().ntnbReal();
        double bazin = bazinFloorPct != null && bazinFloorPct > 0 ? bazinFloorPct / 100.0 : config.acoes().bazinPisoDy();

        ThesisConfig.Macro simMacro = new ThesisConfig.Macro(
                ntnb, config.macro().selicNominal(), config.macro().ipcaAnual(), config.macro().aporteMensalPadrao()
        );
        ThesisConfig.Acoes simAcoes = new ThesisConfig.Acoes(
                bazin, config.acoes().margemSegurancaMinima(), config.acoes().margemSegurancaIdeal(),
                config.acoes().roeMinimo(), config.acoes().roeIdeal(), config.acoes().dividaEbitdaIdeal(),
                config.acoes().dividaEbitdaAceitavel(), config.acoes().dividaEbitdaBloqueio(),
                config.acoes().liquidezCorrenteMinima(), config.acoes().payoutMinimo(), config.acoes().payoutMaximo(),
                config.acoes().piotroskiBloqueio(), config.acoes().altmanZBloqueio()
        );
        ThesisConfig simConfig = new ThesisConfig(
                simMacro, config.pesos(), simAcoes, config.fiis(), config.semaforo(), config.carteira()
        );
        return buildPortfolioSummary(monthlyContribution, simConfig, "BRL");
    }

    public DividendSimulationResponse simulateDividends(DividendSimulationRequest req) {
        BigDecimal aporte = (req != null && req.aporteMensal() != null)
                ? req.aporteMensal()
                : BigDecimal.valueOf(config.macro().aporteMensalPadrao());
        if (aporte.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("O aporte mensal nao pode ser negativo.");
        }

        int horizonte = (req != null && req.horizonteAnos() != null) ? req.horizonteAnos() : 10;
        if (horizonte < 1 || horizonte > 50) {
            throw new IllegalArgumentException("O horizonte deve ficar entre 1 e 50 anos.");
        }

        if (req != null && req.dyAnualPct() != null && (req.dyAnualPct() <= 0 || req.dyAnualPct() > 100)) {
            throw new IllegalArgumentException("O dividend yield anual deve ser maior que 0 e no maximo 100%.");
        }
        if (req != null && req.ntnbRealPct() != null && (req.ntnbRealPct() <= 0 || req.ntnbRealPct() > 30)) {
            throw new IllegalArgumentException("A taxa real da NTN-B deve ficar entre 0 e 30%.");
        }
        if (req != null && req.bazinPisoPct() != null && (req.bazinPisoPct() <= 0 || req.bazinPisoPct() > 30)) {
            throw new IllegalArgumentException("O piso Bazin deve ficar entre 0 e 30%.");
        }
        BigDecimal rendaAlvo = req != null ? req.rendaMensalAlvo() : null;
        if (rendaAlvo != null && rendaAlvo.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("A renda mensal alvo deve ser maior que zero.");
        }

        boolean reinvestir = req == null || req.reinvestirDividendos() == null || req.reinvestirDividendos();
        Double ntnbParam = req != null ? req.ntnbRealPct() : null;
        Double bazinParam = req != null ? req.bazinPisoPct() : null;

        PortfolioSummary scenario = simulateScenario(ntnbParam, aporte, bazinParam);
        BigDecimal patrimonioInicial = scenario.totalCurrentValue().setScale(2, RoundingMode.HALF_UP);
        double defaultDyPct = scenario.portfolioDividendYieldPct().compareTo(BigDecimal.ZERO) > 0
                ? scenario.portfolioDividendYieldPct().doubleValue()
                : (bazinParam != null ? bazinParam : config.acoes().bazinPisoDy() * 100.0);
        double dyAnualPct = (req != null && req.dyAnualPct() != null) ? req.dyAnualPct() : defaultDyPct;
        BigDecimal monthlyRate = BigDecimal.valueOf(dyAnualPct / 100.0 / 12.0);

        BigDecimal patrimonio = patrimonioInicial;
        BigDecimal totalAportado = BigDecimal.ZERO;
        BigDecimal dividendosAcumulados = BigDecimal.ZERO;
        Integer mesesParaAlvo = null;
        List<DividendSimulationYear> evolucao = new ArrayList<>(horizonte);

        int totalMeses = horizonte * 12;
        for (int mes = 1; mes <= totalMeses; mes++) {
            BigDecimal dividendoMes = patrimonio.multiply(monthlyRate);
            dividendosAcumulados = dividendosAcumulados.add(dividendoMes);
            patrimonio = patrimonio.add(aporte);
            if (reinvestir) {
                patrimonio = patrimonio.add(dividendoMes);
            }
            totalAportado = totalAportado.add(aporte);

            BigDecimal rendaMensalAtual = patrimonio.multiply(monthlyRate);
            if (rendaAlvo != null && mesesParaAlvo == null && rendaMensalAtual.compareTo(rendaAlvo) >= 0) {
                mesesParaAlvo = mes;
            }
            if (mes % 12 == 0) {
                BigDecimal rendaMesScaled = rendaMensalAtual.setScale(2, RoundingMode.HALF_UP);
                evolucao.add(new DividendSimulationYear(
                        mes / 12,
                        patrimonio.setScale(2, RoundingMode.HALF_UP),
                        totalAportado.setScale(2, RoundingMode.HALF_UP),
                        rendaMesScaled,
                        rendaMesScaled.multiply(BigDecimal.valueOf(12)).setScale(2, RoundingMode.HALF_UP)
                ));
            }
        }

        BigDecimal rendaMensalInicial = patrimonioInicial.multiply(monthlyRate).setScale(2, RoundingMode.HALF_UP);
        BigDecimal rendaMensalFinal = patrimonio.multiply(monthlyRate).setScale(2, RoundingMode.HALF_UP);

        return new DividendSimulationResponse(
                scenario.moeda(),
                patrimonioInicial,
                patrimonio.setScale(2, RoundingMode.HALF_UP),
                totalAportado.setScale(2, RoundingMode.HALF_UP),
                dividendosAcumulados.setScale(2, RoundingMode.HALF_UP),
                rendaMensalInicial,
                rendaMensalInicial.multiply(BigDecimal.valueOf(12)).setScale(2, RoundingMode.HALF_UP),
                rendaMensalFinal,
                rendaMensalFinal.multiply(BigDecimal.valueOf(12)).setScale(2, RoundingMode.HALF_UP),
                scale2(dyAnualPct),
                aporte.setScale(2, RoundingMode.HALF_UP),
                horizonte,
                reinvestir,
                round2(ntnbParam != null ? ntnbParam : config.macro().ntnbReal() * 100.0),
                round2(bazinParam != null ? bazinParam : config.acoes().bazinPisoDy() * 100.0),
                rendaAlvo != null ? rendaAlvo.setScale(2, RoundingMode.HALF_UP) : null,
                mesesParaAlvo,
                evolucao
        );
    }

    private PortfolioSummary buildPortfolioSummary(BigDecimal monthlyContribution, ThesisConfig activeConfig, String targetCurrency) {
        BigDecimal usdBrl = fxRateService.getUsdBrlRate().rate();
        BigDecimal plannedContribution = monthlyContribution != null && monthlyContribution.compareTo(BigDecimal.ZERO) > 0
                ? monthlyContribution
                : BigDecimal.valueOf(activeConfig.macro().aporteMensalPadrao());

        List<PortfolioPosition> positions = positionCalculator.consolidate(
                tradeRepository.findAllOrderedByUser(currentUserId())
        );
        Map<String, AssetFundamentals> fundamentalsByTicker = fundamentalRepository.findAllAsMap();

        BigDecimal totalInvested = BigDecimal.ZERO;
        BigDecimal totalCurrent = BigDecimal.ZERO;
        BigDecimal estimatedAnnualIncome = BigDecimal.ZERO;

        List<RawAssetSnapshot> snapshots = new ArrayList<>();

        for (PortfolioPosition pos : positions) {
            AssetFundamentals fund = fundamentalsByTicker.get(pos.ticker());
            if (fund == null || !fund.applicableMissing().isEmpty()) {
                Optional<AssetFundamentals> refreshed = marketDataProvider.fetchLiveFundamentals(pos.ticker());
                if (refreshed.isPresent()
                        && (fund == null || refreshed.get().applicableMissing().size() < fund.applicableMissing().size())) {
                    fundamentalRepository.upsertAll(List.of(refreshed.get()));
                    fund = refreshed.get();
                }
            }
            if (fund == null) {
                fund = fallbackFundamentals(pos);
            }
            String assetMoeda = fund.moeda();
            MarketDataProvider.Quote quote = marketDataProvider.getQuote(pos.ticker(), fund.referencePrice());
            BigDecimal currentValueNative = pos.quantity().multiply(quote.price()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal currentValueTarget = fxRateService.convertWithRate(currentValueNative, assetMoeda, targetCurrency, usdBrl);
            BigDecimal investedTarget = fxRateService.convertWithRate(pos.totalInvested(), assetMoeda, targetCurrency, usdBrl);
            BigDecimal annualIncomeTarget = fxRateService.convertWithRate(
                    pos.quantity().multiply(BigDecimal.valueOf(fund.avgDividendPerShare())), assetMoeda, targetCurrency, usdBrl
            );
            ThesisEvaluation evaluation = thesisEngine.evaluateWithConfig(fund, quote.price(), activeConfig);

            totalInvested = totalInvested.add(investedTarget);
            totalCurrent = totalCurrent.add(currentValueTarget);
            estimatedAnnualIncome = estimatedAnnualIncome.add(annualIncomeTarget);
            snapshots.add(new RawAssetSnapshot(pos, fund, quote, currentValueTarget, investedTarget, evaluation));
        }

        List<AssetReport> provisionalReports = new ArrayList<>();
        BigDecimal acoesValue = BigDecimal.ZERO;
        BigDecimal fiisValue = BigDecimal.ZERO;
        BigDecimal globalValue = BigDecimal.ZERO;

        for (RawAssetSnapshot snap : snapshots) {
            BigDecimal weightPct = percentOf(snap.currentValueTarget(), totalCurrent);
            BigDecimal pnl = snap.currentValueTarget().subtract(snap.investedTarget()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal pnlPct = percentOf(pnl, snap.investedTarget());
            BigDecimal yocPct = calculateYocPct(snap.fund().avgDividendPerShare(), snap.pos().averagePrice());

            if (snap.fund().assetType().isGlobal()) {
                globalValue = globalValue.add(snap.currentValueTarget());
            } else if (snap.fund().assetType().isFii()) {
                fiisValue = fiisValue.add(snap.currentValueTarget());
            } else {
                acoesValue = acoesValue.add(snap.currentValueTarget());
            }

            provisionalReports.add(new AssetReport(
                    snap.pos().ticker(),
                    snap.fund().name(),
                    snap.fund().assetType(),
                    snap.fund().sector(),
                    snap.pos().quantity(),
                    snap.pos().averagePrice(),
                    snap.quote().price(),
                    snap.quote().provider(),
                    snap.investedTarget(),
                    snap.currentValueTarget(),
                    pnl,
                    pnlPct,
                    yocPct,
                    weightPct,
                    BigDecimal.valueOf(snap.fund().targetWeight() * 100).setScale(1, RoundingMode.HALF_UP),
                    BigDecimal.ZERO,
                    snap.fund().catalysts(),
                    snap.fund().risks(),
                    snap.fund().dataSource(),
                    snap.evaluation(),
                    snap.fund().moeda(),
                    TipoAtivo.classify(snap.pos().ticker(), snap.fund().assetType())
            ));
        }

        SmartContributionAllocator.AllocationOutput allocation =
                allocator.calculate(provisionalReports, plannedContribution, activeConfig);

        List<AssetReport> finalReports = provisionalReports.stream()
                .map(r -> new AssetReport(
                        r.ticker(), r.name(), r.assetType(), r.sector(), r.quantity(),
                        r.averagePrice(), r.currentPrice(), r.quoteProvider(), r.totalInvested(),
                        r.currentValue(), r.profitLoss(), r.profitLossPct(), r.yieldOnCostPct(),
                        r.currentWeightPct(), r.targetWeightPct(),
                        allocation.suggestedByTicker().getOrDefault(r.ticker(), BigDecimal.ZERO),
                        r.catalysts(), r.risks(), r.fundamentalSource(), r.evaluation(),
                        r.moeda(), r.tipoAtivo()
                ))
                .toList();

        BigDecimal totalPnl = totalCurrent.subtract(totalInvested).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalPnlPct = percentOf(totalPnl, totalInvested);
        BigDecimal portfolioDyPct = percentOf(estimatedAnnualIncome, totalCurrent);
        BigDecimal realReturnPct = calculateFisherRealReturnPct(totalPnlPct, activeConfig.macro().ipcaAnual());

        Map<String, BigDecimal> allocationByClass = new LinkedHashMap<>();
        allocationByClass.put("Acoes", percentOf(acoesValue, totalCurrent));
        allocationByClass.put("FIIs", percentOf(fiisValue, totalCurrent));
        if (globalValue.signum() > 0) {
            allocationByClass.put("Global", percentOf(globalValue, totalCurrent));
        }

        return new PortfolioSummary(
                totalInvested.setScale(2, RoundingMode.HALF_UP),
                totalCurrent.setScale(2, RoundingMode.HALF_UP),
                totalPnl,
                totalPnlPct,
                estimatedAnnualIncome.setScale(2, RoundingMode.HALF_UP),
                estimatedAnnualIncome.divide(BigDecimal.valueOf(12), 2, RoundingMode.HALF_UP),
                portfolioDyPct,
                realReturnPct,
                allocation.hhi(),
                allocation.effectiveAssetCount(),
                plannedContribution.setScale(2, RoundingMode.HALF_UP),
                round2(activeConfig.macro().ntnbReal() * 100),
                round2(activeConfig.macro().selicNominal() * 100),
                round2(activeConfig.macro().ipcaAnual() * 100),
                allocationByClass,
                allocation.concentrationAlerts(),
                finalReports,
                targetCurrency,
                usdBrl
        );
    }

    private BigDecimal calculateYocPct(double avgDividend, BigDecimal averagePrice) {
        if (averagePrice == null || averagePrice.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        return BigDecimal.valueOf(avgDividend)
                .divide(averagePrice, 6, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal calculateFisherRealReturnPct(BigDecimal nominalPct, double ipca) {
        double nominal = nominalPct.doubleValue() / 100.0;
        double real = ((1.0 + nominal) / (1.0 + ipca)) - 1.0;
        return scale2(real * 100.0);
    }

    private BigDecimal percentOf(BigDecimal part, BigDecimal total) {
        if (total.compareTo(BigDecimal.ZERO) <= 0) {
            return BigDecimal.ZERO;
        }
        return part.divide(total, 6, RoundingMode.HALF_UP)
                .multiply(BigDecimal.valueOf(100))
                .setScale(2, RoundingMode.HALF_UP);
    }

    private BigDecimal scale2(double v) {
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private double round2(double v) {
        return scale2(v).doubleValue();
    }

    private AssetFundamentals fallbackFundamentals(PortfolioPosition pos) {
        return new AssetFundamentals(
                pos.ticker(), pos.ticker(), pos.assetType(), "Nao mapeado",
                false, false, false,
                pos.averagePrice().doubleValue(), 0, 0, 0, 0,
                0, 0, 0, 0, 0,
                false, false, false, false,
                0, 0, 0, 0, 0, 0.10,
                "Sem fundamentos cadastrados.", "Cadastre os fundamentos antes de aportar.",
                "Sem fonte", "N/A",
                Set.of(AssetFundamentals.LPA, AssetFundamentals.VPA, AssetFundamentals.ROE, AssetFundamentals.PAYOUT,
                        AssetFundamentals.DIV_LIQ_EBITDA, AssetFundamentals.DIVIDENDOS)
        );
    }

    private record RawAssetSnapshot(
            PortfolioPosition pos,
            AssetFundamentals fund,
            MarketDataProvider.Quote quote,
            BigDecimal currentValueTarget,
            BigDecimal investedTarget,
            ThesisEvaluation evaluation
    ) {}
}
