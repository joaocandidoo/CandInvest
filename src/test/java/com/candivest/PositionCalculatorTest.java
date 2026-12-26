package com.candivest;

import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.PortfolioPosition;
import com.candivest.domain.model.TradeRecord;
import com.candivest.domain.service.PositionCalculator;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PositionCalculatorTest {

    private final PositionCalculator calculator = new PositionCalculator();

    @Test
    void deveCalcularPrecoMedioComTaxasEManterPmNaVenda() {
        List<TradeRecord> trades = List.of(
                new TradeRecord(LocalDate.of(2026, 1, 10), "BBAS3", AssetType.ACAO, OperationType.COMPRA,
                        new BigDecimal("100"), new BigDecimal("20.00"), new BigDecimal("10.00"), "TEST"),
                new TradeRecord(LocalDate.of(2026, 2, 10), "BBAS3", AssetType.ACAO, OperationType.COMPRA,
                        new BigDecimal("100"), new BigDecimal("24.00"), new BigDecimal("10.00"), "TEST"),
                // Venda parcial nao altera o preco medio de R$ 22,10.
                new TradeRecord(LocalDate.of(2026, 3, 10), "BBAS3", AssetType.ACAO, OperationType.VENDA,
                        new BigDecimal("50"), new BigDecimal("26.00"), new BigDecimal("5.00"), "TEST")
        );

        PortfolioPosition pos = calculator.consolidate(trades).get(0);

        assertThat(pos.quantity()).isEqualByComparingTo("150.00");
        assertThat(pos.averagePrice()).isEqualByComparingTo("22.10");
        assertThat(pos.totalInvested()).isEqualByComparingTo("3315.00");
        assertThat(pos.realizedProfitLoss()).isEqualByComparingTo("190.00");
    }

    @Test
    void devePreservarCustoTotalNoDesdobramentoESomarCustoNaBonificacao() {
        List<TradeRecord> trades = List.of(
                new TradeRecord(LocalDate.of(2026, 1, 10), "WEGE3", AssetType.ACAO, OperationType.COMPRA,
                        new BigDecimal("10"), new BigDecimal("40.00"), BigDecimal.ZERO, "TEST"),
                new TradeRecord(LocalDate.of(2026, 2, 10), "WEGE3", AssetType.ACAO, OperationType.DESDOBRAMENTO,
                        new BigDecimal("2"), BigDecimal.ZERO, BigDecimal.ZERO, "TEST"),
                new TradeRecord(LocalDate.of(2026, 3, 10), "WEGE3", AssetType.ACAO, OperationType.BONIFICACAO,
                        new BigDecimal("5"), new BigDecimal("10.00"), BigDecimal.ZERO, "TEST")
        );

        PortfolioPosition pos = calculator.consolidate(trades).get(0);

        assertThat(pos.quantity()).isEqualByComparingTo("25.00");
        assertThat(pos.totalInvested()).isEqualByComparingTo("450.00");
        assertThat(pos.averagePrice()).isEqualByComparingTo("18.00");
    }
}
