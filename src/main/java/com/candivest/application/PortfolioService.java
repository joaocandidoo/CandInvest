package com.candivest.application;

import com.candivest.domain.config.ThesisConfig;
import com.candivest.domain.model.AssetDetailResponse;
import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetReport;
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
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.RedFlagRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PostConstruct;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Service;

import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class PortfolioService {

    private final TradeRepository tradeRepository;
    private final FundamentalRepository fundamentalRepository;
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
            TradeRepository tradeRepository,
            FundamentalRepository fundamentalRepository,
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
        this.tradeRepository = tradeRepository;
        this.fundamentalRepository = fundamentalRepository;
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

    @PostConstruct
    void seedOnFirstBoot() {
        try {
            if (fundamentalRepository.count() == 0 && seedFundamentals.exists()) {
                try (InputStream in = seedFundamentals.getInputStream()) {
                    List<AssetFundamentals> items = objectMapper.readValue(in, new TypeReference<>() {});
                    fundamentalRepository.upsertAll(items);
                }
            }
            if (tradeRepository.count() == 0 && seedCsv.exists()) {
                try (InputStream in = seedCsv.getInputStream()) {
                    tradeRepository.saveAllIgnoreDuplicates(csvImporter.parse(in, "SEED_B3_CSV"));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("Falha ao carregar dados iniciais do Candivest.", e);
        }
    }

    public int importCsv(InputStream inputStream, String filename) {
        List<TradeRecord> parsed = csvImporter.parse(inputStream, filename == null ? "UPLOAD_CSV" : filename);
        return tradeRepository.saveAllIgnoreDuplicates(parsed);
    }

    public List<Map<String, Object>> getSqlAuditInsights() {
        return tradeRepository.queryAuditByTicker();
    }

    // Avalia qualquer ativo da B3 (da carteira ou pesquisado na barra) aplicando o mesmo ThesisEngine e trazendo graficos.
    public Optional<AssetDetailResponse> getAssetDetail(String rawTicker) {
        String ticker = B3MarketDataClient.normalizeTicker(rawTicker);
        if (ticker.isBlank()) {
            return Optional.empty();
        }

        Map<String, PortfolioPosition> positionsByTicker = positionCalculator
                .consolidate(tradeRepository.findAllOrdered())
                .stream()
                .collect(Collectors.toMap(PortfolioPosition::ticker, Function.identity()));

        Map<String, AssetFundamentals> localFundamentals = fundamentalRepository.findAllAsMap();
        PortfolioPosition pos = positionsByTicker.get(ticker);
        AssetFundamentals fund = localFundamentals.get(ticker);

        if (fund == null) {
            Optional<AssetFundamentals> liveFund = marketDataProvider.fetchLiveFundamentals(ticker);
            if (liveFund.isEmpty() && pos == null) {
                return Optional.empty();
            }
            fund = liveFund.orElseGet(() -> fallbackFundamentals(pos));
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
                scale2(fund.roe() * 100.0),
                scale2(fund.netDebtToEbitda()),
                scale2(fund.dailyLiquidity()),
                scale2(fund.vacancyRate() * 100.0),
                scale2(fund.payoutRatio() * 100.0),
                fund.catalysts(),
                fund.risks(),
                fund.dataSource(),
                evaluation,
                redFlagRepository.findByTicker(ticker).orElse(null),
                history.prices(),
                history.dividends()
        ));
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

        List<PortfolioPosition> positions = positionCalculator.consolidate(tradeRepository.findAllOrdered());
        Map<String, AssetFundamentals> fundamentalsByTicker = fundamentalRepository.findAllAsMap();

        BigDecimal totalInvested = BigDecimal.ZERO;
        BigDecimal totalCurrent = BigDecimal.ZERO;
        BigDecimal estimatedAnnualIncome = BigDecimal.ZERO;

        List<RawAssetSnapshot> snapshots = new ArrayList<>();

        for (PortfolioPosition pos : positions) {
            AssetFundamentals fund = fundamentalsByTicker.getOrDefault(
                    pos.ticker(),
                    fallbackFundamentals(pos)
            );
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
                "Sem fonte", "N/A"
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
