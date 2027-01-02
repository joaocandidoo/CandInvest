package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.OperationType;
import com.candivest.domain.model.PortfolioTransaction;
import com.candivest.domain.model.TipoAtivo;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Repository
public class PortfolioTransactionRepository {

    private final JdbcTemplate jdbc;

    public PortfolioTransactionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int countByUser(long userId) {
        Integer cnt = jdbc.queryForObject(
                "SELECT COUNT(*) FROM portfolio_transactions WHERE user_id = ?",
                Integer.class,
                userId
        );
        return cnt == null ? 0 : cnt;
    }

    public long insert(long userId, PortfolioTransaction tx) {
        String sql = """
                INSERT INTO portfolio_transactions
                (user_id, ticker, tipo_operacao, tipo_ativo, moeda, quantidade, preco_unitario, taxas, data_operacao, observacao)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbc.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            ps.setLong(1, userId);
            ps.setString(2, tx.ticker());
            ps.setString(3, tx.tipoOperacao().name());
            ps.setString(4, tx.tipoAtivo().name());
            ps.setString(5, tx.moeda());
            ps.setDouble(6, tx.quantidade().doubleValue());
            ps.setDouble(7, tx.precoUnitario().doubleValue());
            ps.setDouble(8, tx.taxas().doubleValue());
            ps.setString(9, tx.dataOperacao().toString());
            ps.setString(10, tx.observacao() == null ? "" : tx.observacao());
            return ps;
        }, keyHolder);
        Number key = keyHolder.getKey();
        return key == null ? 0L : key.longValue();
    }

    public List<PortfolioTransaction> findByUserFiltered(
            long userId,
            String ticker,
            OperationType tipoOperacao,
            TipoAtivo tipoAtivo,
            YearMonth mes,
            int limit
    ) {
        StringBuilder sql = new StringBuilder("SELECT * FROM portfolio_transactions WHERE user_id = ?");
        List<Object> params = new ArrayList<>();
        params.add(userId);

        if (ticker != null && !ticker.isBlank()) {
            sql.append(" AND ticker = ?");
            params.add(ticker.trim().toUpperCase(Locale.ROOT));
        }
        if (tipoOperacao != null) {
            sql.append(" AND tipo_operacao = ?");
            params.add(tipoOperacao.name());
        }
        if (tipoAtivo != null) {
            sql.append(" AND tipo_ativo = ?");
            params.add(tipoAtivo.name());
        }
        if (mes != null) {
            sql.append(" AND data_operacao >= ? AND data_operacao <= ?");
            params.add(mes.atDay(1).toString());
            params.add(mes.atEndOfMonth().toString());
        }
        sql.append(" ORDER BY data_operacao DESC, id DESC");
        if (limit > 0) {
            sql.append(" LIMIT ?");
            params.add(limit);
        }
        return jdbc.query(sql.toString(), this::mapRow, params.toArray());
    }

    public List<PortfolioTransaction> findAllOrderedAsc(long userId, LocalDate upToDate) {
        return jdbc.query(
                """
                SELECT * FROM portfolio_transactions
                WHERE user_id = ? AND data_operacao <= ?
                ORDER BY data_operacao ASC, id ASC
                """,
                this::mapRow,
                userId,
                upToDate.toString()
        );
    }

    public int deleteByUserAndTicker(long userId, String ticker) {
        return jdbc.update(
                "DELETE FROM portfolio_transactions WHERE user_id = ? AND ticker = ?",
                userId,
                ticker
        );
    }

    private PortfolioTransaction mapRow(ResultSet rs, int rowNum) throws SQLException {
        BigDecimal qty = BigDecimal.valueOf(rs.getDouble("quantidade")).setScale(4, RoundingMode.HALF_UP).stripTrailingZeros();
        if (qty.scale() < 0) qty = qty.setScale(0, RoundingMode.UNNECESSARY);
        BigDecimal price = BigDecimal.valueOf(rs.getDouble("preco_unitario")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal fees = BigDecimal.valueOf(rs.getDouble("taxas")).setScale(2, RoundingMode.HALF_UP);
        BigDecimal total = qty.multiply(price).add(fees).setScale(2, RoundingMode.HALF_UP);
        return new PortfolioTransaction(
                rs.getLong("id"),
                rs.getString("ticker"),
                OperationType.valueOf(rs.getString("tipo_operacao")),
                TipoAtivo.valueOf(rs.getString("tipo_ativo")),
                rs.getString("moeda"),
                qty,
                price,
                fees,
                LocalDate.parse(rs.getString("data_operacao")),
                rs.getString("observacao"),
                total
        );
    }
}
