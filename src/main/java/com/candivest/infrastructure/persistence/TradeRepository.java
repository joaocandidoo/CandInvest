package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.TradeRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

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

    public int count() {
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM trades", Integer.class);
        return total == null ? 0 : total;
    }

    public int saveAllIgnoreDuplicates(List<TradeRecord> trades) {
        int inserted = 0;
        String sql = """
                INSERT OR IGNORE INTO trades
                (trade_date, ticker, asset_type, operation_type, quantity, unit_price, fees, source)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """;
        for (TradeRecord t : trades) {
            inserted += jdbc.update(
                    sql,
                    t.tradeDate().toString(),
                    t.ticker(),
                    t.assetType().name(),
                    t.operationType().name(),
                    t.quantity().doubleValue(),
                    t.unitPrice().doubleValue(),
                    t.fees().doubleValue(),
                    t.source()
            );
        }
        return inserted;
    }

    public List<TradeRecord> findAllOrdered() {
        return jdbc.query(
                """
                SELECT trade_date, ticker, asset_type, operation_type, quantity, unit_price, fees, source
                FROM trades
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
                        rs.getString("source")
                )
        );
    }

    // Consulta analitica direta em SQL para auditar compras, taxas e proventos por ativo.
    public List<Map<String, Object>> queryAuditByTicker() {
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
                GROUP BY ticker, asset_type
                ORDER BY total_comprado DESC
                """
        );
    }
}
