package com.candivest.application;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.TipoAtivo;
import com.candivest.domain.service.PositionCalculator;
import com.candivest.infrastructure.market.MarketDataProvider;
import com.candivest.infrastructure.persistence.AllocationTargetRepository;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.candivest.infrastructure.security.UserContextHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class AllocationTargetService {

    public static final List<TipoAtivo> ALL_CLASSES = List.of(
            TipoAtivo.ACAO,
            TipoAtivo.FII,
            TipoAtivo.ETF,
            TipoAtivo.BDR,
            TipoAtivo.RENDA_FIXA,
            TipoAtivo.TESOURO_SELIC,
            TipoAtivo.FUNDO,
            TipoAtivo.GLOBAL
    );

    private static final Map<TipoAtivo, BigDecimal> DEFAULT_TARGETS = Map.of(
            TipoAtivo.ACAO, new BigDecimal("40.00"),
            TipoAtivo.FII, new BigDecimal("30.00"),
            TipoAtivo.ETF, new BigDecimal("5.00"),
            TipoAtivo.BDR, new BigDecimal("0.00"),
            TipoAtivo.RENDA_FIXA, new BigDecimal("10.00"),
            TipoAtivo.TESOURO_SELIC, new BigDecimal("5.00"),
            TipoAtivo.FUNDO, new BigDecimal("0.00"),
            TipoAtivo.GLOBAL, new BigDecimal("10.00")
    );

    public record TargetItem(
            String classe,
            BigDecimal percentualAlvo,
            BigDecimal percentualAtual,
            BigDecimal desvioPp
    ) {}

    public record AllocationTargetsResponse(
            boolean personalizada,
            BigDecimal somaPercentuais,
            List<TargetItem> metas,
            Map<String, BigDecimal> mapaMetas
    ) {}

    private final AllocationTargetRepository targetRepository;
    private final TradeRepository tradeRepository;
    private final FundamentalRepository fundamentalRepository;
    private final PositionCalculator positionCalculator;
    private final MarketDataProvider marketDataProvider;
    private final FxRateService fxRateService;

    public AllocationTargetService(
            AllocationTargetRepository targetRepository,
            TradeRepository tradeRepository,
            FundamentalRepository fundamentalRepository,
            PositionCalculator positionCalculator,
            MarketDataProvider marketDataProvider,
            FxRateService fxRateService
    ) {
        this.targetRepository = targetRepository;
        this.tradeRepository = tradeRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.positionCalculator = positionCalculator;
        this.marketDataProvider = marketDataProvider;
        this.fxRateService = fxRateService;
    }

    public AllocationTargetsResponse getTargets() {
        long userId = UserContextHolder.getUserIdOrDefault(1L);
        Map<String, BigDecimal> saved = targetRepository.findByUser(userId);
        boolean personalizada = !saved.isEmpty();

        Map<TipoAtivo, BigDecimal> effectiveTargets = new LinkedHashMap<>();
        for (TipoAtivo c : ALL_CLASSES) {
            BigDecimal val = personalizada
                    ? saved.getOrDefault(c.name(), BigDecimal.ZERO)
                    : DEFAULT_TARGETS.getOrDefault(c, BigDecimal.ZERO);
            effectiveTargets.put(c, val.setScale(2, RoundingMode.HALF_UP));
        }

        Map<TipoAtivo, BigDecimal> currentWeights = getCurrentClassWeightsPct(userId);
        List<TargetItem> items = new ArrayList<>();
        Map<String, BigDecimal> mapa = new LinkedHashMap<>();
        BigDecimal sum = BigDecimal.ZERO;

        for (TipoAtivo c : ALL_CLASSES) {
            BigDecimal alvo = effectiveTargets.get(c);
            BigDecimal atual = currentWeights.getOrDefault(c, BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
            BigDecimal desvio = atual.subtract(alvo).setScale(2, RoundingMode.HALF_UP);
            items.add(new TargetItem(c.name(), alvo, atual, desvio));
            mapa.put(c.name(), alvo);
            sum = sum.add(alvo);
        }

        return new AllocationTargetsResponse(
                personalizada,
                sum.setScale(2, RoundingMode.HALF_UP),
                items,
                mapa
        );
    }

    public AllocationTargetsResponse saveTargets(Map<String, BigDecimal> rawTargets) {
        if (rawTargets == null || rawTargets.isEmpty()) {
            throw new IllegalArgumentException("Informe as metas de alocacao somando exatamente 100%.");
        }

        Map<String, BigDecimal> normalized = new LinkedHashMap<>();
        for (TipoAtivo c : ALL_CLASSES) {
            normalized.put(c.name(), BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));
        }

        for (Map.Entry<String, BigDecimal> entry : rawTargets.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank()) {
                throw new IllegalArgumentException("Classe de alocacao vazia nao permitida.");
            }
            String key = entry.getKey().trim().toUpperCase(Locale.ROOT);
            TipoAtivo tipo;
            try {
                tipo = TipoAtivo.valueOf(key);
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException(
                        "Classe invalida: " + entry.getKey()
                                + " (use ACAO, FII, ETF, BDR, RENDA_FIXA, TESOURO_SELIC, FUNDO ou GLOBAL).");
            }
            BigDecimal value = entry.getValue() == null ? BigDecimal.ZERO : entry.getValue();
            if (value.compareTo(BigDecimal.ZERO) < 0 || value.compareTo(new BigDecimal("100")) > 0) {
                throw new IllegalArgumentException("Percentual da classe " + tipo.name() + " deve estar entre 0 e 100.");
            }
            normalized.put(tipo.name(), value.setScale(2, RoundingMode.HALF_UP));
        }

        BigDecimal total = normalized.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).setScale(2, RoundingMode.HALF_UP);
        if (total.compareTo(new BigDecimal("100.00")) != 0) {
            throw new IllegalArgumentException(
                    "A soma das metas deve ser exatamente 100,00% (soma recebida: " + total.toPlainString() + "%).");
        }

        long userId = UserContextHolder.getUserIdOrDefault(1L);
        targetRepository.replaceAll(userId, normalized);
        return getTargets();
    }

    public Map<TipoAtivo, BigDecimal> getCurrentClassWeightsPct() {
        return getCurrentClassWeightsPct(UserContextHolder.getUserIdOrDefault(1L));
    }

    public Map<TipoAtivo, BigDecimal> getCurrentClassWeightsPct(long userId) {
        Map<TipoAtivo, BigDecimal> valueByClass = new LinkedHashMap<>();
        for (TipoAtivo c : ALL_CLASSES) {
            valueByClass.put(c, BigDecimal.ZERO);
        }

        List<PortfolioPosition> positions = positionCalculator.consolidate(tradeRepository.findAllOrderedByUser(userId));
        if (positions.isEmpty()) {
            return valueByClass;
        }
        Map<String, AssetFundamentals> funds = fundamentalRepository.findAllAsMap();
        BigDecimal usdBrl = fxRateService.getUsdBrlRate().rate();
        BigDecimal totalBrl = BigDecimal.ZERO;

        for (PortfolioPosition p : positions) {
            AssetFundamentals f = funds.get(p.ticker());
            double refPrice = f != null ? f.referencePrice() : p.averagePrice().doubleValue();
            BigDecimal quotePrice = marketDataProvider.getQuote(p.ticker(), refPrice).price();
            String moeda = f != null ? f.moeda() : p.moeda();
            BigDecimal valBrl = fxRateService.convertWithRate(p.quantity().multiply(quotePrice), moeda, "BRL", usdBrl);
            TipoAtivo classe = TipoAtivo.classify(p.ticker(), p.assetType());
            valueByClass.merge(classe, valBrl, BigDecimal::add);
            totalBrl = totalBrl.add(valBrl);
        }

        Map<TipoAtivo, BigDecimal> weights = new LinkedHashMap<>();
        for (TipoAtivo c : ALL_CLASSES) {
            BigDecimal val = valueByClass.getOrDefault(c, BigDecimal.ZERO);
            BigDecimal pct = totalBrl.compareTo(BigDecimal.ZERO) > 0
                    ? val.divide(totalBrl, 6, RoundingMode.HALF_UP).multiply(new BigDecimal("100")).setScale(2, RoundingMode.HALF_UP)
                    : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            weights.put(c, pct);
        }
        return weights;
    }
}
