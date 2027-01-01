package com.candivest.application;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.DividendPoint;
import com.candivest.domain.model.HistoryPeriod;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.PortfolioSummary;
import com.candivest.domain.model.TradeRecord;
import com.candivest.domain.service.PositionCalculator;
import com.candivest.infrastructure.market.MarketDataProvider;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.MarketHistoryRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.candivest.infrastructure.security.UserContextHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class PortfolioAnalyticsService {

    public record EvolutionPoint(
            String data,
            BigDecimal patrimonio,
            BigDecimal custo,
            BigDecimal lucroPrejuizo,
            BigDecimal rentabilidadePct
    ) {}

    public record EvolutionResponse(
            String periodo,
            String moeda,
            BigDecimal fxRateUsdBrl,
            BigDecimal patrimonioAtual,
            BigDecimal custoAtual,
            BigDecimal variacaoPeriodoPct,
            List<EvolutionPoint> serie
    ) {}

    public record DividendAgendaItem(
            String ticker,
            String name,
            String moeda,
            String dataPagamento,
            BigDecimal quantidade,
            BigDecimal valorPorCota,
            BigDecimal valorTotal,
            String status
    ) {}

    public record AssetDividendSummary(
            String ticker,
            String name,
            String moeda,
            BigDecimal totalRecebido12m,
            BigDecimal custoPosicao,
            BigDecimal yieldOnCost12mPct
    ) {}

    public record DividendsAgendaResponse(
            String moeda,
            BigDecimal fxRateUsdBrl,
            BigDecimal totalRecebido12m,
            BigDecimal mediaMensal12m,
            BigDecimal yieldOnCost12mPct,
            List<DividendAgendaItem> proximosProventos,
            List<DividendAgendaItem> historicoRecebidos,
            List<AssetDividendSummary> porAtivo
    ) {}

    private final TradeRepository tradeRepository;
    private final FundamentalRepository fundamentalRepository;
    private final MarketHistoryRepository historyRepository;
    private final MarketDataProvider marketDataProvider;
    private final PositionCalculator positionCalculator;
    private final FxRateService fxRateService;
    private final PortfolioService portfolioService;

    public PortfolioAnalyticsService(
            TradeRepository tradeRepository,
            FundamentalRepository fundamentalRepository,
            MarketHistoryRepository historyRepository,
            MarketDataProvider marketDataProvider,
            PositionCalculator positionCalculator,
            FxRateService fxRateService,
            PortfolioService portfolioService
    ) {
        this.tradeRepository = tradeRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.historyRepository = historyRepository;
        this.marketDataProvider = marketDataProvider;
        this.positionCalculator = positionCalculator;
        this.fxRateService = fxRateService;
        this.portfolioService = portfolioService;
    }

    public EvolutionResponse getEvolution(String periodoParam, String moedaParam) {
        HistoryPeriod hp = HistoryPeriod.parse(periodoParam);
        String moeda = fxRateService.normalizeCurrency(moedaParam);
        BigDecimal usdBrl = fxRateService.getUsdBrlRate().rate();
        long userId = UserContextHolder.getUserIdOrDefault(1L);

        List<TradeRecord> trades = tradeRepository.findAllOrderedByUser(userId);
        if (trades.isEmpty()) {
            return new EvolutionResponse(hp.code(), moeda, usdBrl,
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP),
                    List.of());
        }

        LocalDate today = LocalDate.now();
        LocalDate firstTrade = trades.get(0).tradeDate();
        LocalDate windowStart = hp == HistoryPeriod.MAX ? firstTrade : hp.startDate(today);
        if (windowStart.isAfter(today)) {
            windowStart = today;
        }

        Map<String, AssetFundamentals> funds = fundamentalRepository.findAllAsMap();
        Set<String> tickers = trades.stream().map(TradeRecord::ticker).collect(Collectors.toSet());
        Map<String, NavigableMap<LocalDate, BigDecimal>> priceMaps = new LinkedHashMap<>();
        Map<String, String> currencyByTicker = new LinkedHashMap<>();

        for (String ticker : tickers) {
            AssetFundamentals f = funds.get(ticker);
            double refPrice = f != null ? f.referencePrice() : 0.0;
            double annualDiv = f != null ? f.avgDividendPerShare() : 0.0;
            String fetchPeriod = (hp == HistoryPeriod.A10 || hp == HistoryPeriod.MAX) ? hp.code() : "5A";
            marketDataProvider.getHistory(ticker, fetchPeriod, refPrice, annualDiv);
            priceMaps.put(ticker, historyRepository.findPriceSeriesMap(ticker, LocalDate.of(1990, 1, 1)));
            currencyByTicker.put(ticker, f != null ? f.moeda() : "BRL");
        }

        List<LocalDate> grid = buildDateGrid(windowStart, today, hp);
        List<EvolutionPoint> serie = new ArrayList<>(grid.size());

        int tradeIdx = 0;
        Map<String, PositionTrack> state = new LinkedHashMap<>();
        for (LocalDate date : grid) {
            while (tradeIdx < trades.size() && !trades.get(tradeIdx).tradeDate().isAfter(date)) {
                TradeRecord t = trades.get(tradeIdx++);
                currencyByTicker.putIfAbsent(t.ticker(), t.moeda());
                state.computeIfAbsent(t.ticker(), k -> new PositionTrack()).apply(t);
            }

            BigDecimal patrimonio = BigDecimal.ZERO;
            BigDecimal custo = BigDecimal.ZERO;
            for (Map.Entry<String, PositionTrack> e : state.entrySet()) {
                PositionTrack pt = e.getValue();
                if (pt.quantity.compareTo(BigDecimal.ZERO) <= 0) {
                    continue;
                }
                String ticker = e.getKey();
                String assetMoeda = currencyByTicker.getOrDefault(ticker, "BRL");
                NavigableMap<LocalDate, BigDecimal> pm = priceMaps.get(ticker);
                BigDecimal unitPrice = resolvePriceOnDate(pm, date, pt.averagePrice());
                BigDecimal valConverted = fxRateService.convertWithRate(pt.quantity.multiply(unitPrice), assetMoeda, moeda, usdBrl);
                BigDecimal costConverted = fxRateService.convertWithRate(pt.totalCost, assetMoeda, moeda, usdBrl);
                patrimonio = patrimonio.add(valConverted);
                custo = custo.add(costConverted);
            }

            BigDecimal pat = patrimonio.setScale(2, RoundingMode.HALF_UP);
            BigDecimal cst = custo.setScale(2, RoundingMode.HALF_UP);
            BigDecimal pnl = pat.subtract(cst).setScale(2, RoundingMode.HALF_UP);
            BigDecimal rentPct = cst.compareTo(BigDecimal.ZERO) > 0
                    ? pnl.divide(cst, 6, RoundingMode.HALF_UP).multiply(new BigDecimal("100")).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            serie.add(new EvolutionPoint(date.toString(), pat, cst, pnl, rentPct));
        }

        // Alinha o ultimo ponto (hoje) e os totais com o mesmo calculo em tempo real de GET /api/carteira/resumo
        PortfolioSummary liveSummary = portfolioService.getConsolidatedPortfolio(null, moeda);
        BigDecimal livePat = liveSummary.totalCurrentValue().setScale(2, RoundingMode.HALF_UP);
        BigDecimal liveCusto = liveSummary.totalInvested().setScale(2, RoundingMode.HALF_UP);
        BigDecimal livePnl = liveSummary.totalProfitLoss().setScale(2, RoundingMode.HALF_UP);
        BigDecimal liveRentPct = liveSummary.totalProfitLossPct().setScale(2, RoundingMode.HALF_UP);

        if (!serie.isEmpty()) {
            EvolutionPoint prevLast = serie.get(serie.size() - 1);
            serie.set(serie.size() - 1, new EvolutionPoint(
                    prevLast.data(), livePat, liveCusto, livePnl, liveRentPct
            ));
        } else {
            serie.add(new EvolutionPoint(today.toString(), livePat, liveCusto, livePnl, liveRentPct));
        }

        EvolutionPoint last = serie.get(serie.size() - 1);
        return new EvolutionResponse(
                hp.code(),
                moeda,
                liveSummary.fxRateUsdBrl() != null ? liveSummary.fxRateUsdBrl() : usdBrl,
                last.patrimonio(),
                last.custo(),
                last.rentabilidadePct(),
                serie
        );
    }

    public DividendsAgendaResponse getDividendsAgenda(String moedaParam) {
        return getDividendsAgenda(moedaParam, "1A");
    }

    public DividendsAgendaResponse getDividendsAgenda(String moedaParam, String periodoParam) {
        HistoryPeriod hp;
        try {
            hp = HistoryPeriod.parse(periodoParam);
        } catch (IllegalArgumentException e) {
            hp = HistoryPeriod.A1;
        }
        String moeda = fxRateService.normalizeCurrency(moedaParam);
        BigDecimal usdBrl = fxRateService.getUsdBrlRate().rate();
        long userId = UserContextHolder.getUserIdOrDefault(1L);

        List<TradeRecord> trades = tradeRepository.findAllOrderedByUser(userId);
        List<PortfolioPosition> positions = positionCalculator.consolidate(trades);
        Map<String, AssetFundamentals> funds = fundamentalRepository.findAllAsMap();

        LocalDate today = LocalDate.now();
        LocalDate cutoff12m = today.minusMonths(12);
        LocalDate histCutoff = hp.startDate(today);
        LocalDate fetchFrom = histCutoff.isBefore(cutoff12m) ? histCutoff : cutoff12m;
        String fetchPeriod = (hp == HistoryPeriod.A10 || hp == HistoryPeriod.MAX) ? hp.code() : "5A";

        List<DividendAgendaItem> historico = new ArrayList<>();
        List<DividendAgendaItem> proximos = new ArrayList<>();
        List<AssetDividendSummary> porAtivo = new ArrayList<>();

        BigDecimal totalRecebido12m = BigDecimal.ZERO;
        BigDecimal totalCustoCarteira = BigDecimal.ZERO;

        for (PortfolioPosition pos : positions) {
            AssetFundamentals f = funds.get(pos.ticker());
            String name = f != null ? f.name() : pos.ticker();
            String assetMoeda = f != null ? f.moeda() : pos.moeda();
            double refPrice = f != null ? f.referencePrice() : pos.averagePrice().doubleValue();
            double annualDiv = f != null ? f.avgDividendPerShare() : 0.0;

            marketDataProvider.getHistory(pos.ticker(), fetchPeriod, refPrice, annualDiv);
            List<DividendPoint> divs = historyRepository.findDividends(pos.ticker(), fetchFrom);
            BigDecimal costConverted = fxRateService.convertWithRate(pos.totalInvested(), assetMoeda, moeda, usdBrl);
            totalCustoCarteira = totalCustoCarteira.add(costConverted);

            BigDecimal assetTotal12m = BigDecimal.ZERO;
            for (DividendPoint d : divs) {
                LocalDate payDate;
                try {
                    payDate = LocalDate.parse(d.date());
                } catch (DateTimeParseException e) {
                    continue;
                }
                BigDecimal qtyOnDate = quantityHeldOn(trades, pos.ticker(), payDate);
                if (qtyOnDate.compareTo(BigDecimal.ZERO) <= 0) {
                    qtyOnDate = pos.quantity();
                }
                BigDecimal unitConv = fxRateService.convertExact(d.amount(), assetMoeda, moeda, usdBrl, 4);
                BigDecimal totalConv = unitConv.multiply(qtyOnDate).setScale(2, RoundingMode.HALF_UP);
                if (payDate.isAfter(today)) {
                    proximos.add(new DividendAgendaItem(
                            pos.ticker(), name, moeda, payDate.toString(),
                            qtyOnDate, unitConv, totalConv, "ANUNCIADO"
                    ));
                } else {
                    if (!payDate.isBefore(histCutoff)) {
                        historico.add(new DividendAgendaItem(
                                pos.ticker(), name, moeda, payDate.toString(),
                                qtyOnDate, unitConv, totalConv, "PAGO"
                        ));
                    }
                    if (!payDate.isBefore(cutoff12m)) {
                        assetTotal12m = assetTotal12m.add(totalConv);
                    }
                }
            }

            // Se nao houve historico de dividendos no SQLite mas o ativo paga dividendo medio, estima ultimos 12m
            if (assetTotal12m.compareTo(BigDecimal.ZERO) == 0 && annualDiv > 0) {
                BigDecimal estAnnual = fxRateService.convertWithRate(
                        BigDecimal.valueOf(annualDiv).multiply(pos.quantity()), assetMoeda, moeda, usdBrl
                );
                assetTotal12m = estAnnual;
            }

            // Projecao de proximos proventos (3 meses) com base no dividendo medio e cadencia do ativo
            if (annualDiv > 0) {
                appendProjectedDividends(proximos, pos, name, assetMoeda, moeda, usdBrl, annualDiv, today);
            }

            BigDecimal yocPct = costConverted.compareTo(BigDecimal.ZERO) > 0
                    ? assetTotal12m.divide(costConverted, 6, RoundingMode.HALF_UP)
                            .multiply(new BigDecimal("100")).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

            porAtivo.add(new AssetDividendSummary(
                    pos.ticker(), name, moeda,
                    assetTotal12m.setScale(2, RoundingMode.HALF_UP),
                    costConverted.setScale(2, RoundingMode.HALF_UP),
                    yocPct
            ));
            totalRecebido12m = totalRecebido12m.add(assetTotal12m);
        }

        proximos.sort(Comparator.comparing(DividendAgendaItem::dataPagamento));
        historico.sort(Comparator.comparing(DividendAgendaItem::dataPagamento).reversed());
        porAtivo.sort(Comparator.comparing(AssetDividendSummary::totalRecebido12m).reversed());

        BigDecimal total12mScaled = totalRecebido12m.setScale(2, RoundingMode.HALF_UP);
        BigDecimal mediaMensal = total12mScaled.divide(new BigDecimal("12"), 2, RoundingMode.HALF_UP);
        BigDecimal yocCarteira = totalCustoCarteira.compareTo(BigDecimal.ZERO) > 0
                ? total12mScaled.divide(totalCustoCarteira, 6, RoundingMode.HALF_UP)
                        .multiply(new BigDecimal("100")).setScale(2, RoundingMode.HALF_UP)
                : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        return new DividendsAgendaResponse(
                moeda, usdBrl, total12mScaled, mediaMensal, yocCarteira,
                proximos, historico, porAtivo
        );
    }

    private void appendProjectedDividends(
            List<DividendAgendaItem> proximos,
            PortfolioPosition pos,
            String name,
            String assetMoeda,
            String moeda,
            BigDecimal usdBrl,
            double annualDiv,
            LocalDate today
    ) {
        boolean monthly = pos.assetType().isFii() || Set.of("O", "STAG", "MAIN", "JEPI").contains(pos.ticker());
        int payoutsPerYear = monthly ? 12 : 4;
        int stepMonths = 12 / payoutsPerYear;
        BigDecimal estUnit = fxRateService.convertExact(
                BigDecimal.valueOf(annualDiv / payoutsPerYear), assetMoeda, moeda, usdBrl, 4
        );
        BigDecimal estTotal = estUnit.multiply(pos.quantity()).setScale(2, RoundingMode.HALF_UP);
        LocalDate nextDate = today.plusMonths(1).withDayOfMonth(Math.min(15, today.plusMonths(1).lengthOfMonth()));
        int count = monthly ? 3 : 1;
        for (int i = 0; i < count; i++) {
            LocalDate projDate = nextDate.plusMonths((long) i * stepMonths);
            proximos.add(new DividendAgendaItem(
                    pos.ticker(), name, moeda, projDate.toString(),
                    pos.quantity(), estUnit, estTotal, "ESTIMADO"
            ));
        }
    }

    private static List<LocalDate> buildDateGrid(LocalDate start, LocalDate end, HistoryPeriod hp) {
        List<LocalDate> dates = new ArrayList<>();
        int stepDays = switch (hp) {
            case D7, M1 -> 1;
            case M3, M6, YTD, A1 -> 7;
            case A2 -> 14;
            case A5, A10, MAX -> 30;
        };
        for (LocalDate d = start; d.isBefore(end); d = d.plusDays(stepDays)) {
            dates.add(d);
        }
        if (dates.isEmpty() || !dates.get(dates.size() - 1).equals(end)) {
            dates.add(end);
        }
        return dates;
    }

    private static BigDecimal resolvePriceOnDate(NavigableMap<LocalDate, BigDecimal> pm, LocalDate date, BigDecimal fallback) {
        if (pm == null || pm.isEmpty()) {
            return fallback;
        }
        Map.Entry<LocalDate, BigDecimal> floor = pm.floorEntry(date);
        if (floor != null) {
            return floor.getValue();
        }
        Map.Entry<LocalDate, BigDecimal> ceil = pm.ceilingEntry(date);
        return ceil != null ? ceil.getValue() : fallback;
    }

    private static BigDecimal quantityHeldOn(List<TradeRecord> trades, String ticker, LocalDate date) {
        BigDecimal qty = BigDecimal.ZERO;
        for (TradeRecord t : trades) {
            if (!t.ticker().equals(ticker) || t.tradeDate().isAfter(date)) {
                continue;
            }
            switch (t.operationType()) {
                case COMPRA, SUBSCRICAO, BONIFICACAO -> qty = qty.add(t.quantity());
                case DESDOBRAMENTO -> qty = qty.multiply(t.quantity());
                case VENDA -> qty = qty.subtract(t.quantity()).max(BigDecimal.ZERO);
                default -> {}
            }
        }
        return qty;
    }

    private static final class PositionTrack {
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal totalCost = BigDecimal.ZERO;

        void apply(TradeRecord t) {
            switch (t.operationType()) {
                case COMPRA, SUBSCRICAO -> {
                    quantity = quantity.add(t.quantity());
                    totalCost = totalCost.add(t.quantity().multiply(t.unitPrice()).add(t.fees()));
                }
                case BONIFICACAO -> {
                    quantity = quantity.add(t.quantity());
                    totalCost = totalCost.add(t.quantity().multiply(t.unitPrice()));
                }
                case DESDOBRAMENTO -> quantity = quantity.multiply(t.quantity());
                case VENDA -> {
                    if (quantity.compareTo(BigDecimal.ZERO) <= 0) return;
                    BigDecimal avg = averagePrice();
                    BigDecimal sold = t.quantity().min(quantity);
                    quantity = quantity.subtract(sold);
                    totalCost = quantity.compareTo(BigDecimal.ZERO) == 0
                            ? BigDecimal.ZERO
                            : totalCost.subtract(avg.multiply(sold));
                }
                default -> {}
            }
        }

        BigDecimal averagePrice() {
            if (quantity.compareTo(BigDecimal.ZERO) <= 0) return BigDecimal.ZERO;
            return totalCost.divide(quantity, 8, RoundingMode.HALF_UP);
        }
    }
}
