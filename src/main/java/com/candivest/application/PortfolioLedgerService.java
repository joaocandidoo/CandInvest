package com.candivest.application;

import com.candivest.domain.model.AssetFundamentals;
import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.PortfolioTransaction;
import com.candivest.domain.model.TipoAtivo;
import com.candivest.domain.model.TradeRecord;
import com.candivest.infrastructure.market.B3MarketDataClient;
import com.candivest.infrastructure.persistence.FundamentalRepository;
import com.candivest.infrastructure.persistence.PortfolioTransactionRepository;
import com.candivest.infrastructure.persistence.TradeRepository;
import com.candivest.infrastructure.security.UserContextHolder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Service
public class PortfolioLedgerService {

    private static final Logger log = LoggerFactory.getLogger(PortfolioLedgerService.class);

    private final PortfolioTransactionRepository txRepository;
    private final TradeRepository tradeRepository;
    private final FundamentalRepository fundamentalRepository;
    private final PortfolioService portfolioService;
    private final FxRateService fxRateService;
    private final JdbcTemplate jdbc;

    public PortfolioLedgerService(
            PortfolioTransactionRepository txRepository,
            TradeRepository tradeRepository,
            FundamentalRepository fundamentalRepository,
            PortfolioService portfolioService,
            FxRateService fxRateService,
            JdbcTemplate jdbc
    ) {
        this.txRepository = txRepository;
        this.tradeRepository = tradeRepository;
        this.fundamentalRepository = fundamentalRepository;
        this.portfolioService = portfolioService;
        this.fxRateService = fxRateService;
        this.jdbc = jdbc;
    }

    public record CreateOperationRequest(
            String ticker,
            String tipoOperacao,
            String tipoAtivo,
            String moeda,
            BigDecimal quantidade,
            BigDecimal precoUnitario,
            BigDecimal taxas,
            String dataOperacao,
            String observacao
    ) {}

    public record BatchItemRequest(
            String ticker,
            BigDecimal quantidade,
            BigDecimal precoMedio,
            String dataOperacao,
            String moeda
    ) {}

    public record BatchRegisterResponse(
            String status,
            int totalRecebidos,
            int totalRegistrados,
            List<PortfolioTransaction> itens,
            String message
    ) {}

    public record ActivityResponse(
            int total,
            List<PortfolioTransaction> operacoes
    ) {}

    private long currentUserId() {
        return UserContextHolder.getUserIdOrDefault(1L);
    }

    @Transactional
    public PortfolioTransaction registerOperation(CreateOperationRequest req) {
        if (req == null) {
            throw new IllegalArgumentException("Dados da operacao nao informados.");
        }
        String ticker = B3MarketDataClient.normalizeTicker(req.ticker());
        if (ticker.isBlank() || (!B3MarketDataClient.isB3Ticker(ticker) && !B3MarketDataClient.isGlobalTicker(ticker))) {
            throw new IllegalArgumentException("Informe um ticker B3 ou Global valido (ex: PETR4, ITUB4, MXRF11, AAPL).");
        }
        OperationType op = parseOperation(req.tipoOperacao());
        if (req.quantidade() == null || req.quantidade().compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalArgumentException("A quantidade deve ser maior que zero.");
        }
        if (req.precoUnitario() == null || req.precoUnitario().compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("O preco unitario nao pode ser negativo.");
        }
        BigDecimal fees = req.taxas() == null ? BigDecimal.ZERO : req.taxas();
        if (fees.compareTo(BigDecimal.ZERO) < 0) {
            throw new IllegalArgumentException("As taxas nao podem ser negativas.");
        }
        LocalDate dataOp = parseDateOrToday(req.dataOperacao());
        BigDecimal qty = req.quantidade().setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
        if (qty.scale() < 0) qty = qty.setScale(0, RoundingMode.UNNECESSARY);
        BigDecimal unitPrice = req.precoUnitario().setScale(2, RoundingMode.HALF_UP);
        BigDecimal feesScaled = fees.setScale(2, RoundingMode.HALF_UP);

        AssetFundamentals fund = portfolioService.ensureFundamentalsForTicker(ticker, unitPrice);
        AssetType assetType = fund.assetType();
        TipoAtivo tipoAtivo = (req.tipoAtivo() != null && !req.tipoAtivo().isBlank())
                ? parseTipoAtivo(req.tipoAtivo())
                : TipoAtivo.classify(ticker, assetType);
        String moeda = (req.moeda() != null && !req.moeda().isBlank())
                ? fxRateService.normalizeCurrency(req.moeda())
                : (tipoAtivo == TipoAtivo.GLOBAL || assetType.isGlobal() ? "USD" : "BRL");

        String obs = req.observacao() == null ? "" : req.observacao().trim();
        BigDecimal total = qty.multiply(unitPrice).add(feesScaled).setScale(2, RoundingMode.HALF_UP);

        long userId = currentUserId();
        PortfolioTransaction txDraft = new PortfolioTransaction(
                null, ticker, op, tipoAtivo, moeda, qty, unitPrice, feesScaled, dataOp, obs, total
        );
        long id = txRepository.insert(userId, txDraft);

        TradeRecord trade = new TradeRecord(
                dataOp, ticker, assetType, op, qty, unitPrice, feesScaled, "OPERACAO_MANUAL", moeda
        );
        tradeRepository.saveAllIgnoreDuplicates(userId, List.of(trade));

        return new PortfolioTransaction(
                id, ticker, op, tipoAtivo, moeda, qty, unitPrice, feesScaled, dataOp, obs, total
        );
    }

    @Transactional
    public BatchRegisterResponse registerBatch(List<BatchItemRequest> items) {
        if (items == null || items.isEmpty()) {
            throw new IllegalArgumentException("Envie ao menos um item para cadastro em lote.");
        }
        try {
            jdbc.execute("PRAGMA busy_timeout=10000");
        } catch (DataAccessException e) {
            log.debug("Nao foi possivel ajustar PRAGMA busy_timeout no SQLite: {}", e.getMessage());
        }

        // Valida todos os itens antes de gravar (garante atomicidade total em uma unica transacao SQLite).
        record ValidatedBatchItem(String ticker, BigDecimal qty, BigDecimal avgPrice, LocalDate data, String moeda) {}
        List<ValidatedBatchItem> validated = new ArrayList<>(items.size());

        for (int i = 0; i < items.size(); i++) {
            BatchItemRequest item = items.get(i);
            String prefix = "Item " + (i + 1) + ": ";
            if (item == null) {
                throw new IllegalArgumentException(prefix + "dados invalidos.");
            }
            String ticker = B3MarketDataClient.normalizeTicker(item.ticker());
            if (ticker.isBlank() || (!B3MarketDataClient.isB3Ticker(ticker) && !B3MarketDataClient.isGlobalTicker(ticker))) {
                throw new IllegalArgumentException(prefix + "ticker invalido ('" + item.ticker() + "').");
            }
            if (item.quantidade() == null || item.quantidade().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException(prefix + "quantidade deve ser maior que zero.");
            }
            if (item.precoMedio() == null || item.precoMedio().compareTo(BigDecimal.ZERO) <= 0) {
                throw new IllegalArgumentException(prefix + "precoMedio deve ser maior que zero.");
            }
            LocalDate dataOp = parseDateOrToday(item.dataOperacao());
            String moeda = (item.moeda() != null && !item.moeda().isBlank())
                    ? fxRateService.normalizeCurrency(item.moeda())
                    : (B3MarketDataClient.isGlobalTicker(ticker) ? "USD" : "BRL");
            BigDecimal qty = item.quantidade().setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
            if (qty.scale() < 0) qty = qty.setScale(0, RoundingMode.UNNECESSARY);
            validated.add(new ValidatedBatchItem(ticker, qty, item.precoMedio().setScale(2, RoundingMode.HALF_UP), dataOp, moeda));
        }

        long userId = currentUserId();
        Map<String, AssetFundamentals> existingFunds = fundamentalRepository.findAllAsMap();
        List<PortfolioTransaction> saved = new ArrayList<>(validated.size());

        for (ValidatedBatchItem v : validated) {
            AssetFundamentals fund = existingFunds.get(v.ticker());
            if (fund == null) {
                fund = portfolioService.ensureFundamentalsForTicker(v.ticker(), v.avgPrice());
                existingFunds.put(v.ticker(), fund);
            }
            AssetType assetType = fund.assetType();
            TipoAtivo tipoAtivo = TipoAtivo.classify(v.ticker(), assetType);
            BigDecimal total = v.qty().multiply(v.avgPrice()).setScale(2, RoundingMode.HALF_UP);

            TradeRecord trade = new TradeRecord(
                    v.data(), v.ticker(), assetType, OperationType.COMPRA,
                    v.qty(), v.avgPrice(), BigDecimal.ZERO, "CADASTRO_LOTE", v.moeda()
            );
            tradeRepository.saveAllIgnoreDuplicates(userId, List.of(trade));

            PortfolioTransaction txDraft = new PortfolioTransaction(
                    null, v.ticker(), OperationType.COMPRA, tipoAtivo, v.moeda(),
                    v.qty(), v.avgPrice(), BigDecimal.ZERO, v.data(), "Cadastro em lote", total
            );
            long id = txRepository.insert(userId, txDraft);
            saved.add(new PortfolioTransaction(
                    id, v.ticker(), OperationType.COMPRA, tipoAtivo, v.moeda(),
                    v.qty(), v.avgPrice(), BigDecimal.ZERO, v.data(), "Cadastro em lote", total
            ));
        }

        return new BatchRegisterResponse(
                "OK",
                items.size(),
                saved.size(),
                saved,
                saved.size() + " ativo(s) cadastrado(s) em lote com sucesso."
        );
    }

    public ActivityResponse listActivity(
            String ticker,
            String tipoOperacao,
            String tipoAtivo,
            String mes,
            Integer limite
    ) {
        OperationType op = (tipoOperacao == null || tipoOperacao.isBlank()) ? null : parseOperation(tipoOperacao);
        TipoAtivo tipo = (tipoAtivo == null || tipoAtivo.isBlank()) ? null : parseTipoAtivo(tipoAtivo);
        YearMonth ym = (mes == null || mes.isBlank()) ? null : parseYearMonth(mes);
        String cleanTicker = (ticker == null || ticker.isBlank()) ? null : B3MarketDataClient.normalizeTicker(ticker);
        int effectiveLimit = limite == null ? 200 : Math.max(1, Math.min(limite, 1000));

        List<PortfolioTransaction> list = txRepository.findByUserFiltered(
                currentUserId(), cleanTicker, op, tipo, ym, effectiveLimit
        );
        return new ActivityResponse(list.size(), list);
    }

    private static OperationType parseOperation(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("tipoOperacao obrigatorio (COMPRA ou VENDA).");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (!norm.equals("COMPRA") && !norm.equals("VENDA")) {
            throw new IllegalArgumentException("tipoOperacao invalido: " + raw + " (use COMPRA ou VENDA).");
        }
        return OperationType.valueOf(norm);
    }

    private static TipoAtivo parseTipoAtivo(String raw) {
        try {
            return TipoAtivo.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new IllegalArgumentException("tipoAtivo invalido: " + raw);
        }
    }

    private static LocalDate parseDateOrToday(String raw) {
        if (raw == null || raw.isBlank()) {
            return LocalDate.now();
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("dataOperacao invalida: " + raw + " (use YYYY-MM-DD).");
        }
    }

    private static YearMonth parseYearMonth(String raw) {
        try {
            return YearMonth.parse(raw.trim());
        } catch (DateTimeParseException | NullPointerException e) {
            throw new IllegalArgumentException("mes invalido: " + raw + " (use YYYY-MM).");
        }
    }
}
