package com.candivest.infrastructure.persistence;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

@Repository
public class FxRateRepository {

    public record FxRateRow(String pair, String rateDate, BigDecimal rate, String provider, String fetchedAt) {}

    private final JdbcTemplate jdbc;

    public FxRateRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<FxRateRow> findByPairAndDate(String pair, LocalDate date) {
        List<FxRateRow> rows = jdbc.query(
                "SELECT pair, rate_date, rate, provider, fetched_at FROM fx_rates WHERE pair = ? AND rate_date = ?",
                (rs, i) -> new FxRateRow(
                        rs.getString("pair"),
                        rs.getString("rate_date"),
                        BigDecimal.valueOf(rs.getDouble("rate")).setScale(4, RoundingMode.HALF_UP),
                        rs.getString("provider"),
                        rs.getString("fetched_at")
                ),
                pair,
                date.toString()
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<FxRateRow> findLatest(String pair) {
        List<FxRateRow> rows = jdbc.query(
                "SELECT pair, rate_date, rate, provider, fetched_at FROM fx_rates WHERE pair = ? ORDER BY rate_date DESC LIMIT 1",
                (rs, i) -> new FxRateRow(
                        rs.getString("pair"),
                        rs.getString("rate_date"),
                        BigDecimal.valueOf(rs.getDouble("rate")).setScale(4, RoundingMode.HALF_UP),
                        rs.getString("provider"),
                        rs.getString("fetched_at")
                ),
                pair
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public void upsert(String pair, LocalDate date, BigDecimal rate, String provider, String fetchedAtIso) {
        if (rate == null || rate.compareTo(BigDecimal.ZERO) <= 0) {
            return;
        }
        jdbc.update(
                """
                INSERT INTO fx_rates (pair, rate_date, rate, provider, fetched_at)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT(pair, rate_date) DO UPDATE SET
                    rate = excluded.rate,
                    provider = excluded.provider,
                    fetched_at = excluded.fetched_at
                """,
                pair,
                date.toString(),
                rate.setScale(4, RoundingMode.HALF_UP).doubleValue(),
                provider,
                fetchedAtIso
        );
    }
}
