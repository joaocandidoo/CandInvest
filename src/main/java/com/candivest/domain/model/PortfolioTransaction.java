package com.candivest.domain.model;

import java.math.BigDecimal;
import java.time.LocalDate;

public record PortfolioTransaction(
        Long id,
        String ticker,
        OperationType tipoOperacao,
        TipoAtivo tipoAtivo,
        String moeda,
        BigDecimal quantidade,
        BigDecimal precoUnitario,
        BigDecimal taxas,
        LocalDate dataOperacao,
        String observacao,
        BigDecimal valorTotal
) {
}
