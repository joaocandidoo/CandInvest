package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.TradeRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@Repository
public class TradeRepository {

    private final JdbcTemplate jdbc;

    public TradeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int countAll() {
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM trades", Integer.class);
        return total == null ? 0 : total;
    }

    public int countByUser(long userId) {
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM trades WHERE user_id = ?", Integer.class, userId);
        return total == null ? 0 : total;
    }

    public int saveAllIgnoreDuplicates(long userId, List<TradeRecord> trades) {
        int inserted = 0;
        String sql = """
                INSERT OR IGNORE INTO trades
                (user_id, trade_date, ticker, asset_type, operation_type, quantity, unit_price, fees, source, moeda)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        for (TradeRecord t : trades) {
            inserted += jdbc.update(
                    sql,
                    userId,
                    t.tradeDate().toString(),
                    t.ticker(),
                    t.assetType().name(),
                    t.operationType().name(),
                    t.quantity().doubleValue(),
                    t.unitPrice().doubleValue(),
                    t.fees().doubleValue(),
                    t.source(),
                    t.moeda()
            );
        }
        return inserted;
    }

    @Transactional
    public void replaceTickerPosition(long userId, TradeRecord consolidatedTrade) {
        jdbc.update("DELETE FROM trades WHERE user_id = ? AND ticker = ?", userId, consolidatedTrade.ticker());
        saveAllIgnoreDuplicates(userId, List.of(consolidatedTrade));
    }

    @Transactional
    public int deleteTickerPosition(long userId, String ticker) {
        return jdbc.update("DELETE FROM trades WHERE user_id = ? AND ticker = ?", userId, ticker);
    }

    public List<TradeRecord> findAllOrderedByUser(long userId) {
        return jdbc.query(
                """
                SELECT trade_date, ticker, asset_type, operation_type, quantity, unit_price, fees, source, COALESCE(moeda, 'BRL') AS moeda
                FROM trades
                WHERE user_id = ?
                ORDER BY trade_date ASC, id ASC
                """,
                (rs, i) -> new TradeRecord(
                        LocalDate.parse(rs.getString("trade_date")),
                        rs.getString("ticker"),
                        AssetType.valueOf(rs.getString("asset_type")),
                        OperationType.valueOf(rs.getString("operation_type")),
                        BigDecimal.valueOf(rs.getDouble("quantity")),
                        BigDecimal.valueOf(rs.getDouble("unit_price")),
                        BigDecimal.valueOf(rs.getDouble("fees")),
                        rs.getString("source"),
                        rs.getString("moeda")
                ),
                userId
        );
    }

    // Consulta analitica direta em SQL para auditar compras, taxas e proventos por ativo do usuario logado.
    public List<Map<String, Object>> queryAuditByTicker(long userId) {
        return jdbc.queryForList(
                """
                SELECT
                    ticker,
                    asset_type,
                    COUNT(*) AS lancamentos,
                    ROUND(SUM(CASE WHEN operation_type IN ('COMPRA','SUBSCRICAO') THEN quantity * unit_price + fees ELSE 0 END), 2) AS total_comprado,
                    ROUND(SUM(CASE WHEN operation_type = 'PROVENTO' THEN quantity * unit_price ELSE 0 END), 2) AS proventos_recebidos,
                    ROUND(SUM(fees), 2) AS total_taxas
                FROM trades
                WHERE user_id = ?
                GROUP BY ticker, asset_type
                ORDER BY total_comprado DESC
                """,
                userId
        );
    }
}
