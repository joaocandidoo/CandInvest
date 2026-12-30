package com.candivest.domain.service;

import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.TradeRecord;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// Aplica as regras de preco medio da Receita Federal (compra soma taxas; venda nao altera o PM).
@Service
public class PositionCalculator {

    private static final int CALC_SCALE = 8;

    public List<PortfolioPosition> consolidate(List<TradeRecord> trades) {
        List<TradeRecord> ordered = trades.stream()
                .sorted(Comparator.comparing(TradeRecord::tradeDate))
                .toList();

        Map<String, PositionState> byTicker = new LinkedHashMap<>();

        for (TradeRecord trade : ordered) {
            PositionState state = byTicker.computeIfAbsent(
                    trade.ticker(),
                    k -> new PositionState(trade.ticker(), trade.assetType(), trade.moeda())
            );
            state.apply(trade);
        }

        return byTicker.values().stream()
                .filter(s -> s.quantity.compareTo(BigDecimal.ZERO) > 0)
                .map(PositionState::toPosition)
                .toList();
    }

    private static final class PositionState {
        private final String ticker;
        private final AssetType assetType;
        private final String moeda;
        private BigDecimal quantity = BigDecimal.ZERO;
        private BigDecimal totalCost = BigDecimal.ZERO;
        private BigDecimal realizedPnl = BigDecimal.ZERO;
        private BigDecimal dividends12m = BigDecimal.ZERO;

        private PositionState(String ticker, AssetType assetType, String moeda) {
            this.ticker = ticker;
            this.assetType = assetType;
            this.moeda = (moeda == null || moeda.isBlank())
                    ? (assetType != null && assetType.isGlobal() ? "USD" : "BRL")
                    : moeda.trim().toUpperCase();
        }

        private void apply(TradeRecord t) {
            switch (t.operationType()) {
                case COMPRA, SUBSCRICAO -> {
                    BigDecimal operationCost = t.quantity().multiply(t.unitPrice()).add(t.fees());
                    quantity = quantity.add(t.quantity());
                    totalCost = totalCost.add(operationCost);
                }
                case BONIFICACAO -> {
                    // Bonificacao entra pelo custo unitario divulgado pela empresa.
                    quantity = quantity.add(t.quantity());
                    totalCost = totalCost.add(t.quantity().multiply(t.unitPrice()));
                }
                case DESDOBRAMENTO -> {
                    // Quantidade muda pelo fator informado; custo total permanece intacto.
                    quantity = quantity.multiply(t.quantity());
                }
                case VENDA -> {
                    if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
                        return;
                    }
                    BigDecimal avgPrice = averagePrice();
                    BigDecimal soldQty = t.quantity().min(quantity);
                    BigDecimal costOfSold = avgPrice.multiply(soldQty);
                    BigDecimal netProceeds = soldQty.multiply(t.unitPrice()).subtract(t.fees());

                    realizedPnl = realizedPnl.add(netProceeds.subtract(costOfSold));
                    quantity = quantity.subtract(soldQty);
                    totalCost = quantity.compareTo(BigDecimal.ZERO) == 0
                            ? BigDecimal.ZERO
                            : totalCost.subtract(costOfSold);
                }
                case PROVENTO -> dividends12m = dividends12m.add(t.quantity().multiply(t.unitPrice()));
            }
        }

        private BigDecimal averagePrice() {
            if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
                return BigDecimal.ZERO;
            }
            return totalCost.divide(quantity, CALC_SCALE, RoundingMode.HALF_UP);
        }

        private PortfolioPosition toPosition() {
            return new PortfolioPosition(
                    ticker,
                    assetType,
                    quantity.setScale(2, RoundingMode.HALF_UP),
                    averagePrice().setScale(2, RoundingMode.HALF_UP),
                    totalCost.setScale(2, RoundingMode.HALF_UP),
                    realizedPnl.setScale(2, RoundingMode.HALF_UP),
                    dividends12m.setScale(2, RoundingMode.HALF_UP),
                    moeda
            );
        }
    }
}
