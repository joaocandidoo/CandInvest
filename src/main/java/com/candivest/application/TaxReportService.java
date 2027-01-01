package com.candivest.application;

import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.PortfolioTransaction;
import com.candivest.domain.model.TipoAtivo;
import com.candivest.infrastructure.persistence.PortfolioTransactionRepository;
import com.candivest.infrastructure.security.UserContextHolder;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Service
public class TaxReportService {

    public static final BigDecimal EXEMPTION_LIMIT_BRL = new BigDecimal("20000.00");
    public static final BigDecimal WARNING_THRESHOLD_BRL = new BigDecimal("16000.00");
    private static final List<TipoAtivo> TAX_CLASSES = List.of(
            TipoAtivo.ACAO, TipoAtivo.FII, TipoAtivo.ETF, TipoAtivo.BDR, TipoAtivo.GLOBAL
    );

    private static final String DISCLAIMER =
            "Estimativa auxiliar apurada com base nas operacoes registradas no CandInvest. "
                    + "Nao substitui apuracao oficial: confira sempre com suas notas de corretagem, "
                    + "DARFs anteriores e o sistema ReVar/Receita Federal.";

    public record ClassTaxSummary(
            String classe,
            BigDecimal totalVendasBrl,
            BigDecimal lucroPrejuizoLiquidoBrl,
            BigDecimal aliquotaReferenciaPct,
            BigDecimal impostoEstimadoBrl,
            boolean isento,
            int operacoesVenda
    ) {}

    public record TaxReportResponse(
            String mes,
            BigDecimal vendasMesAcoesBrl,
            BigDecimal limiteIsencaoBrl,
            BigDecimal percentualUsado,
            BigDecimal saldoRestanteIsencao,
            String statusIsencao,
            BigDecimal fxRateUsdBrl,
            Map<String, ClassTaxSummary> resumoPorClasse,
            BigDecimal impostoTotalEstimadoBrl,
            String avisoLegal
    ) {}

    private final PortfolioTransactionRepository txRepository;
    private final FxRateService fxRateService;

    public TaxReportService(PortfolioTransactionRepository txRepository, FxRateService fxRateService) {
        this.txRepository = txRepository;
        this.fxRateService = fxRateService;
    }

    public TaxReportResponse calculateMonthlyReport(String mesParam) {
        YearMonth targetMonth = parseYearMonth(mesParam);
        long userId = UserContextHolder.getUserIdOrDefault(1L);
        BigDecimal usdBrl = fxRateService.getUsdBrlRate().rate();

        List<PortfolioTransaction> allTx = txRepository.findAllOrderedAsc(userId, targetMonth.atEndOfMonth());

        Map<String, TickerCostState> stateByTicker = new LinkedHashMap<>();
        Map<TipoAtivo, ClassAccumulator> accByClass = new LinkedHashMap<>();
        for (TipoAtivo c : TAX_CLASSES) {
            accByClass.put(c, new ClassAccumulator());
        }

        for (PortfolioTransaction tx : allTx) {
            TickerCostState st = stateByTicker.computeIfAbsent(tx.ticker(), k -> new TickerCostState());
            boolean inTargetMonth = YearMonth.from(tx.dataOperacao()).equals(targetMonth);

            BigDecimal unitPriceBrl = fxRateService.convertExact(tx.precoUnitario(), tx.moeda(), "BRL", usdBrl, 8);
            BigDecimal feesBrl = fxRateService.convertExact(tx.taxas(), tx.moeda(), "BRL", usdBrl, 8);

            if (tx.tipoOperacao() == OperationType.COMPRA) {
                st.buy(tx.quantidade(), unitPriceBrl, feesBrl);
            } else if (tx.tipoOperacao() == OperationType.VENDA) {
                SaleResult sale = st.sell(tx.quantidade(), unitPriceBrl, feesBrl);
                if (inTargetMonth) {
                    TipoAtivo taxClass = normalizeTaxClass(tx.tipoAtivo());
                    ClassAccumulator acc = accByClass.computeIfAbsent(taxClass, k -> new ClassAccumulator());
                    acc.totalSalesBrl = acc.totalSalesBrl.add(sale.grossProceedsBrl());
                    acc.netPnlBrl = acc.netPnlBrl.add(sale.realizedPnlBrl());
                    acc.saleCount++;
                }
            }
        }

        BigDecimal vendasAcoes = accByClass.get(TipoAtivo.ACAO).totalSalesBrl.setScale(2, RoundingMode.HALF_UP);
        BigDecimal pctUsado = vendasAcoes
                .divide(EXEMPTION_LIMIT_BRL, 6, RoundingMode.HALF_UP)
                .multiply(new BigDecimal("100"))
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal saldoRestante = EXEMPTION_LIMIT_BRL.subtract(vendasAcoes).max(BigDecimal.ZERO).setScale(2, RoundingMode.HALF_UP);
        String statusIsencao;
        if (vendasAcoes.compareTo(EXEMPTION_LIMIT_BRL) > 0) {
            statusIsencao = "TRIBUTAVEL";
        } else if (vendasAcoes.compareTo(WARNING_THRESHOLD_BRL) >= 0) {
            statusIsencao = "ATENCAO_PROXIMO_LIMITE";
        } else {
            statusIsencao = "ISENTO";
        }

        Map<String, ClassTaxSummary> resumo = new LinkedHashMap<>();
        BigDecimal impostoTotal = BigDecimal.ZERO;

        for (TipoAtivo c : TAX_CLASSES) {
            ClassAccumulator acc = accByClass.get(c);
            BigDecimal sales = acc.totalSalesBrl.setScale(2, RoundingMode.HALF_UP);
            BigDecimal pnl = acc.netPnlBrl.setScale(2, RoundingMode.HALF_UP);

            boolean isento = c == TipoAtivo.ACAO && vendasAcoes.compareTo(EXEMPTION_LIMIT_BRL) <= 0;
            BigDecimal aliquota = c == TipoAtivo.FII ? new BigDecimal("20.00") : new BigDecimal("15.00");
            BigDecimal imposto = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
            if (!isento && pnl.compareTo(BigDecimal.ZERO) > 0) {
                imposto = pnl.multiply(aliquota)
                        .divide(new BigDecimal("100"), 2, RoundingMode.HALF_UP);
            }
            impostoTotal = impostoTotal.add(imposto);

            resumo.put(c.name(), new ClassTaxSummary(
                    c.name(), sales, pnl, aliquota, imposto, isento, acc.saleCount
            ));
        }

        return new TaxReportResponse(
                targetMonth.toString(),
                vendasAcoes,
                EXEMPTION_LIMIT_BRL,
                pctUsado,
                saldoRestante,
                statusIsencao,
                usdBrl,
                resumo,
                impostoTotal.setScale(2, RoundingMode.HALF_UP),
                DISCLAIMER
        );
    }

    private static TipoAtivo normalizeTaxClass(TipoAtivo tipo) {
        if (tipo == null) return TipoAtivo.ACAO;
        return switch (tipo) {
            case FII -> TipoAtivo.FII;
            case ETF -> TipoAtivo.ETF;
            case BDR -> TipoAtivo.BDR;
            case GLOBAL -> TipoAtivo.GLOBAL;
            default -> TipoAtivo.ACAO;
        };
    }

    private static YearMonth parseYearMonth(String raw) {
        if (raw == null || raw.isBlank()) {
            return YearMonth.now();
        }
        try {
            return YearMonth.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Parametro mes invalido: " + raw + " (use YYYY-MM).");
        }
    }

    private record SaleResult(BigDecimal grossProceedsBrl, BigDecimal realizedPnlBrl) {}

    private static final class ClassAccumulator {
        BigDecimal totalSalesBrl = BigDecimal.ZERO;
        BigDecimal netPnlBrl = BigDecimal.ZERO;
        int saleCount = 0;
    }

    private static final class TickerCostState {
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal totalCostBrl = BigDecimal.ZERO;

        void buy(BigDecimal qty, BigDecimal unitPriceBrl, BigDecimal feesBrl) {
            BigDecimal opCost = qty.multiply(unitPriceBrl).add(feesBrl);
            quantity = quantity.add(qty);
            totalCostBrl = totalCostBrl.add(opCost);
        }

        SaleResult sell(BigDecimal qty, BigDecimal unitPriceBrl, BigDecimal feesBrl) {
            BigDecimal gross = qty.multiply(unitPriceBrl);
            BigDecimal netProceeds = gross.subtract(feesBrl);
            if (quantity.compareTo(BigDecimal.ZERO) <= 0) {
                return new SaleResult(gross, netProceeds);
            }
            BigDecimal avgPrice = totalCostBrl.divide(quantity, 8, RoundingMode.HALF_UP);
            BigDecimal soldFromPosition = qty.min(quantity);
            BigDecimal costOfSold = avgPrice.multiply(soldFromPosition);
            BigDecimal pnl = netProceeds.subtract(avgPrice.multiply(qty));

            quantity = quantity.subtract(soldFromPosition);
            totalCostBrl = quantity.compareTo(BigDecimal.ZERO) == 0
                    ? BigDecimal.ZERO
                    : totalCostBrl.subtract(costOfSold);
            return new SaleResult(gross, pnl);
        }
    }
}
