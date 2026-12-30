package com.candivest.application;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetDetailResponse;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetReport;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.domain.model.ThesisEvaluation;
import com.candivest.domain.model.TradeRecord;
import com.candivest.domain.service.PositionCalculator;
import com.candivest.domain.service.SmartContributionAllocator;
import com.candivest.domain.service.ThesisEngine;
import com.candivest.infrastructure.csv.B3CsvImporter;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.market.MarketDataProvider;
import com.candivest.infrastructure.persistence.DatabaseMigrationService;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.MarketCatalogRepository;
import com.candivest.infrastructure.persistence.RedFlagRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.candivest.infrastructure.security.UserContextHolder;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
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
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class PortfolioService {

    private final DatabaseMigrationService migrationService;
    private final TradeRepository tradeRepository;
    private final FundamentalRepository fundamentalRepository;
    private final MarketCatalogRepository marketCatalogRepository;
    private final RedFlagRepository redFlagRepository;
    private final B3CsvImporter csvImporter;
    private final PositionCalculator positionCalculator;
    private final MarketDataProvider marketDataProvider;
    private final ThesisEngine thesisEngine;
    private final SmartContributionAllocator allocator;
    private final ThesisConfig config;
    private final ObjectMapper objectMapper;
    private final Resource seedCsv;
    private final Resource seedFundamentals;

    public PortfolioService(
            DatabaseMigrationService migrationService,
            TradeRepository tradeRepository,
            FundamentalRepository fundamentalRepository,
            MarketCatalogRepository marketCatalogRepository,
            RedFlagRepository redFlagRepository,
            B3CsvImporter csvImporter,
            PositionCalculator positionCalculator,
            MarketDataProvider marketDataProvider,
            ThesisEngine thesisEngine,
            SmartContributionAllocator allocator,
            ThesisConfig config,
            ObjectMapper objectMapper,
            @Value("${candivest.seed.csv-resource}") Resource seedCsv,
            @Value("${candivest.seed.fundamentals-resource}") Resource seedFundamentals
    ) {
        this.migrationService = migrationService;
        this.tradeRepository = tradeRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.marketCatalogRepository = marketCatalogRepository;
        this.redFlagRepository = redFlagRepository;
        this.csvImporter = csvImporter;
        this.positionCalculator = positionCalculator;
        this.marketDataProvider = marketDataProvider;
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
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao carregar dados iniciais do Candivest.", e);
        }
    }

    private long currentUserId() {
        return UserContextHolder.getUserIdOrDefault(1L);
    }

    public QuickAddResult quickAddAsset(QuickAddRequest request) {
        String ticker = B3MarketDataClient.normalizeTicker(request.ticker());
        if (ticker.isBlank() || !ticker.matches("^[A-Z]{4}\\d{1,2}$")) {
            throw new IllegalArgumentException("Informe um codigo B3 valido (ex: PETR4, ITUB4, MXRF11).");
        }
        if (request.quantity() == null || request.quantity().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("A quantidade deve ser maior que zero.");
        }
        if (request.averagePrice() == null || request.averagePrice().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("Informe o preco medio pago por acao/cota.");
        }

        BigDecimal qty = request.quantity().setScale(2, RoundingMode.HALF_UP);
        BigDecimal avgPrice = request.averagePrice().setScale(2, RoundingMode.HALF_UP);

        AssetFundamentals fund = ensureFundamentalsForTicker(ticker, avgPrice);
        TradeRecord trade = new TradeRecord(
                LocalDate.now(),
                ticker,
                fund.assetType(),
                OperationType.COMPRA,
                qty,
                avgPrice,
                BigDecimal.ZERO,
                "CADASTRO_RAPIDO"
        );

        long userId = currentUserId();
        if (request.replacePosition()) {
            tradeRepository.replaceTickerPosition(userId, trade);
        } else {
            int inserted = tradeRepository.saveAllIgnoreDuplicates(userId, List.of(trade));
            if (inserted == 0) {
                // Caso ja exista compra identica hoje, atualiza a posicao consolidada com a soma das quantidades.
                Optional<PortfolioPosition> existingPos = positionCalculator
                        .consolidate(tradeRepository.findAllOrderedByUser(userId))
                        .stream()
                        .filter(p -> p.ticker().equals(ticker))
                        .findFirst();
                if (existingPos.isPresent()) {
                    PortfolioPosition p = existingPos.get();
                    BigDecimal newQty = p.quantity().add(qty);
                    BigDecimal newTotal = p.totalInvested().add(qty.multiply(avgPrice));
                    BigDecimal newAvg = newTotal.divide(newQty, 2, RoundingMode.HALF_UP);
                    tradeRepository.replaceTickerPosition(userId, new TradeRecord(
                            LocalDate.now(), ticker, fund.assetType(), OperationType.COMPRA,
                            newQty, newAvg, BigDecimal.ZERO, "CADASTRO_RAPIDO"
                    ));
                }
            }
        }

        AssetDetailResponse detail = getAssetDetail(ticker).orElseThrow();
        String msg = String.format(
                "%s adicionado a carteira! Cotacao atual R$ %s (%s) · Veredito %s (Nota %d/100).",
                detail.ticker(),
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

    private AssetFundamentals ensureFundamentalsForTicker(String ticker, BigDecimal fallbackPrice) {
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
        boolean isFinancial = B3MarketDataClient.detectFinancialSector(ticker, ticker);
        boolean isCyclical = B3MarketDataClient.detectCyclical(ticker, ticker);
        String sector = B3MarketDataClient.inferSectorLabel(type, isFinancial, isCyclical);

        AssetFundamentals offlineCreated = new AssetFundamentals(
                ticker,
                ticker,
                type,
                sector,
                isFinancial,
                isCyclical,
                true,
                resolvedPrice,
                type.isFii() ? 0.0 : 0.0,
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
                "Dados fundamentalistas completos aguardam sincronizacao com B3 ou relatorio gerencial.",
                "Cadastro Rapido B3",
                LocalDate.now().toString(),
                Set.of(AssetFundamentals.LPA, AssetFundamentals.VPA, AssetFundamentals.ROE, AssetFundamentals.PAYOUT,
                        AssetFundamentals.DIV_LIQ_EBITDA, AssetFundamentals.DIVIDENDOS)
        );
        fundamentalRepository.upsertAll(List.of(offlineCreated));
        return offlineCreated;
    }

    public List<Map<String, Object>> getSqlAuditInsights() {
        return tradeRepository.queryAuditByTicker(currentUserId());
    }

    // Avalia qualquer ativo da B3 (da carteira do usuario logado ou pesquisado na barra) aplicando o mesmo ThesisEngine e trazendo graficos.
    public Optional<AssetDetailResponse> getAssetDetail(String rawTicker) {
        String ticker = B3MarketDataClient.normalizeTicker(rawTicker);
        if (ticker.isBlank()) {
            return Optional.empty();
        }

        Map<String, PortfolioPosition> positionsByTicker = positionCalculator
                .consolidate(tradeRepository.findAllOrderedByUser(currentUserId()))
                .stream()
                .collect(Collectors.toMap(PortfolioPosition::ticker, Function.identity()));

        Map<String, AssetFundamentals> localFundamentals = fundamentalRepository.findAllAsMap();
        PortfolioPosition pos = positionsByTicker.get(ticker);
        AssetFundamentals fund = localFundamentals.get(ticker);

        if (fund != null && !fund.applicableMissing().isEmpty()) {
            Optional<AssetFundamentals> refreshed = marketDataProvider.fetchLiveFundamentals(ticker);
            if (refreshed.isPresent()
                    && refreshed.get().applicableMissing().size() < fund.applicableMissing().size()) {
                fundamentalRepository.upsertAll(List.of(refreshed.get()));
                fund = refreshed.get();
            }
        }

        if (fund == null) {
            Optional<AssetFundamentals> liveFund = marketDataProvider.fetchLiveFundamentals(ticker);
            if (liveFund.isPresent()) {
                fundamentalRepository.upsertAll(List.of(liveFund.get()));
                fund = liveFund.get();
            } else {
                Optional<com.candivest.domain.model.MarketCatalogItem> catOpt = marketCatalogRepository.findByTicker(rawTicker.trim().toUpperCase());
                if (catOpt.isEmpty()) {
                    catOpt = marketCatalogRepository.findByTicker(ticker);
                }
                if (catOpt.isPresent()) {
                    return Optional.of(buildDetailFromCatalogItem(catOpt.get(), pos));
                }
                if (pos == null) {
                    return Optional.empty();
                }
                fund = fallbackFundamentals(pos);
            }
        }

        MarketDataProvider.Quote quote = marketDataProvider.getQuote(ticker, fund.referencePrice());
        BigDecimal price = quote.price().compareTo(BigDecimal.ZERO) > 0
                ? quote.price()
                : BigDecimal.valueOf(fund.referencePrice()).setScale(2, RoundingMode.HALF_UP);

        MarketDataProvider.AssetHistory history = marketDataProvider.getHistory(
                ticker, price.doubleValue(), fund.avgDividendPerShare()
        );

        ThesisEvaluation evaluation = thesisEngine.evaluate(fund, price);

        boolean inPortfolio = pos != null;
        BigDecimal qty = inPortfolio ? pos.quantity() : BigDecimal.ZERO;
        BigDecimal avgPrice = inPortfolio ? pos.averagePrice() : BigDecimal.ZERO;
        BigDecimal currentVal = inPortfolio ? qty.multiply(price).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
        BigDecimal yocPct = calculateYocPct(fund.avgDividendPerShare(), avgPrice);

        double dyPct = fund.dividendYield12m() > 0
                ? fund.dividendYield12m() * 100.0
                : (price.doubleValue() > 0 ? (fund.avgDividendPerShare() / price.doubleValue()) * 100.0 : 0.0);

        return Optional.of(new AssetDetailResponse(
                ticker,
                fund.name(),
                fund.assetType(),
                fund.sector(),
                inPortfolio,
                qty,
                avgPrice,
                price,
                quote.provider(),
                currentVal,
                yocPct,
                scale2(dyPct),
                fund.isMissing(AssetFundamentals.ROE) ? null : scale2(fund.roe() * 100.0),
                fund.isMissing(AssetFundamentals.DIV_LIQ_EBITDA) ? null : scale2(fund.netDebtToEbitda()),
                scale2(fund.dailyLiquidity()),
                scale2(fund.vacancyRate() * 100.0),
                fund.isMissing(AssetFundamentals.PAYOUT) ? null : scale2(fund.payoutRatio() * 100.0),
                fund.catalysts(),
                fund.risks(),
                fund.dataSource(),
                evaluation,
                redFlagRepository.findByTicker(ticker).orElse(null),
                history.prices(),
                history.dividends(),
                fund.dataSource(),
                evaluation.cdiPct(),
                evaluation.tetoAjustadoCdi(),
                evaluation.motivoIndisponibilidade()
        ));
    }

    private AssetDetailResponse buildDetailFromCatalogItem(
            com.candivest.domain.model.MarketCatalogItem item,
            PortfolioPosition pos
    ) {
        boolean inPortfolio = pos != null;
        BigDecimal qty = inPortfolio ? pos.quantity() : BigDecimal.ZERO;
        BigDecimal avgPrice = inPortfolio ? pos.averagePrice() : BigDecimal.ZERO;
        BigDecimal price = item.price() != null ? item.price() : BigDecimal.ZERO;
        BigDecimal currentVal = inPortfolio ? qty.multiply(price).setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO;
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
                item.shortSummary(),
                item.shortSummary(),
                List.of(),
                item.tetoBarsi6(),
                item.tetoAjustadoCdi(),
                item.cdiPct(),
                item.verdict().name(),
                item.camposFaltantes(),
                item.motivoIndisponibilidade()
        );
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
                item.shortSummary(),
                item.motivoIndisponibilidade() != null ? item.motivoIndisponibilidade() : "Avalie riscos da classe antes de investir.",
                item.fonteDados(),
                eval,
                null,
                List.of(),
                List.of(),
                item.fonteDados(),
                item.cdiPct(),
                item.tetoAjustadoCdi(),
                item.motivoIndisponibilidade()
        );
    }

    public PortfolioSummary getConsolidatedPortfolio(BigDecimal monthlyContribution) {
        return buildPortfolioSummary(monthlyContribution, this.config);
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
        return buildPortfolioSummary(monthlyContribution, simConfig);
    }

    private PortfolioSummary buildPortfolioSummary(BigDecimal monthlyContribution, ThesisConfig activeConfig) {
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
            MarketDataProvider.Quote quote = marketDataProvider.getQuote(pos.ticker(), fund.referencePrice());
            BigDecimal currentValue = pos.quantity().multiply(quote.price()).setScale(2, RoundingMode.HALF_UP);
            ThesisEvaluation evaluation = thesisEngine.evaluateWithConfig(fund, quote.price(), activeConfig);

            totalInvested = totalInvested.add(pos.totalInvested());
            totalCurrent = totalCurrent.add(currentValue);
            estimatedAnnualIncome = estimatedAnnualIncome.add(
                    pos.quantity().multiply(BigDecimal.valueOf(fund.avgDividendPerShare()))
            );
            snapshots.add(new RawAssetSnapshot(pos, fund, quote, currentValue, evaluation));
        }

        List<AssetReport> provisionalReports = new ArrayList<>();
        BigDecimal acoesValue = BigDecimal.ZERO;
        BigDecimal fiisValue = BigDecimal.ZERO;

        for (RawAssetSnapshot snap : snapshots) {
            BigDecimal weightPct = percentOf(snap.currentValue(), totalCurrent);
            BigDecimal pnl = snap.currentValue().subtract(snap.pos().totalInvested()).setScale(2, RoundingMode.HALF_UP);
            BigDecimal pnlPct = percentOf(pnl, snap.pos().totalInvested());
            BigDecimal yocPct = calculateYocPct(snap.fund().avgDividendPerShare(), snap.pos().averagePrice());

            if (snap.fund().assetType().isFii()) {
                fiisValue = fiisValue.add(snap.currentValue());
            } else {
                acoesValue = acoesValue.add(snap.currentValue());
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
                    snap.pos().totalInvested(),
                    snap.currentValue(),
                    pnl,
                    pnlPct,
                    yocPct,
                    weightPct,
                    BigDecimal.valueOf(snap.fund().targetWeight() * 100).setScale(1, RoundingMode.HALF_UP),
                    BigDecimal.ZERO,
                    snap.fund().catalysts(),
                    snap.fund().risks(),
                    snap.fund().dataSource(),
                    snap.evaluation()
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
                        r.catalysts(), r.risks(), r.fundamentalSource(), r.evaluation()
                ))
                .toList();

        BigDecimal totalPnl = totalCurrent.subtract(totalInvested).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalPnlPct = percentOf(totalPnl, totalInvested);
        BigDecimal portfolioDyPct = percentOf(estimatedAnnualIncome, totalCurrent);
        BigDecimal realReturnPct = calculateFisherRealReturnPct(totalPnlPct, activeConfig.macro().ipcaAnual());

        Map<String, BigDecimal> allocationByClass = new LinkedHashMap<>();
        allocationByClass.put("Acoes", percentOf(acoesValue, totalCurrent));
        allocationByClass.put("FIIs", percentOf(fiisValue, totalCurrent));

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
                finalReports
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
            BigDecimal currentValue,
            ThesisEvaluation evaluation
    ) {}
}
