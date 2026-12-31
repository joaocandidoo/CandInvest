package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.DividendPoint;
import com.candivest.domain.model.PricePoint;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.TreeMap;

@Repository
public class MarketHistoryRepository {

    private final JdbcTemplate jdbc;
    private final Object writeLock = new Object();

    public MarketHistoryRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<PricePoint> findPrices(String ticker, LocalDate fromDate) {
        String clean = ticker.trim().toUpperCase(Locale.ROOT);
        return jdbc.query(
                """
                SELECT trade_date, close_price
                FROM price_history
                WHERE ticker = ? AND trade_date >= ?
                ORDER BY trade_date ASC
                """,
                (rs, i) -> new PricePoint(
                        rs.getString("trade_date"),
                        BigDecimal.valueOf(rs.getDouble("close_price")).setScale(2, RoundingMode.HALF_UP)
                ),
                clean,
                fromDate.toString()
        );
    }

    public NavigableMap<LocalDate, BigDecimal> findPriceSeriesMap(String ticker, LocalDate fromDate) {
        NavigableMap<LocalDate, BigDecimal> map = new TreeMap<>();
        for (PricePoint p : findPrices(ticker, fromDate)) {
            try {
                map.put(LocalDate.parse(p.date()), p.price());
            } catch (Exception ignored) {
            }
        }
        return map;
    }

    public List<DividendPoint> findDividends(String ticker, LocalDate fromDate) {
        String clean = ticker.trim().toUpperCase(Locale.ROOT);
        return jdbc.query(
                """
                SELECT pay_date, amount
                FROM dividend_history
                WHERE ticker = ? AND pay_date >= ?
                ORDER BY pay_date ASC
                """,
                (rs, i) -> new DividendPoint(
                        rs.getString("pay_date"),
                        BigDecimal.valueOf(rs.getDouble("amount")).setScale(4, RoundingMode.HALF_UP)
                ),
                clean,
                fromDate.toString()
        );
    }

    public Optional<Instant> findLastFetchedAt(String ticker) {
        String clean = ticker.trim().toUpperCase(Locale.ROOT);
        List<String> rows = jdbc.query(
                "SELECT MAX(fetched_at) FROM price_history WHERE ticker = ?",
                (rs, i) -> rs.getString(1),
                clean
        );
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Instant.parse(rows.get(0)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public Optional<LocalDate> findOldestPriceDate(String ticker) {
        String clean = ticker.trim().toUpperCase(Locale.ROOT);
        List<String> rows = jdbc.query(
                "SELECT MIN(trade_date) FROM price_history WHERE ticker = ?",
                (rs, i) -> rs.getString(1),
                clean
        );
        if (rows.isEmpty() || rows.get(0) == null || rows.get(0).isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(LocalDate.parse(rows.get(0)));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public int countPrices(String ticker) {
        String clean = ticker.trim().toUpperCase(Locale.ROOT);
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM price_history WHERE ticker = ?",
                Integer.class,
                clean
        );
        return total == null ? 0 : total;
    }

    @Transactional
    public void upsertPrices(String ticker, String moeda, String provider, List<PricePoint> prices) {
        if (prices == null || prices.isEmpty()) {
            return;
        }
        String clean = ticker.trim().toUpperCase(Locale.ROOT);
        String curr = (moeda == null || moeda.isBlank()) ? "BRL" : moeda.trim().toUpperCase(Locale.ROOT);
        String nowIso = Instant.now().toString();
        String sql = """
                INSERT INTO price_history (ticker, trade_date, close_price, moeda, provider, fetched_at)
                VALUES (?, ?, ?, ?, ?, ?)
                ON CONFLICT(ticker, trade_date) DO UPDATE SET
                    close_price = excluded.close_price,
                    moeda = excluded.moeda,
                    provider = excluded.provider,
                    fetched_at = excluded.fetched_at
                """;
        List<Object[]> batch = new ArrayList<>(prices.size());
        for (PricePoint p : prices) {
            if (p.date() == null || p.price() == null || p.price().signum() <= 0) {
                continue;
            }
            if (!p.date().matches("^\\d{4}-\\d{2}-\\d{2}$")) {
                continue;
            }
            batch.add(new Object[]{clean, p.date(), p.price().doubleValue(), curr, provider, nowIso});
        }
        if (!batch.isEmpty()) {
            synchronized (writeLock) {
                jdbc.batchUpdate(sql, batch);
            }
        }
    }

    @Transactional
    public void upsertDividends(String ticker, String moeda, String provider, List<DividendPoint> dividends) {
        if (dividends == null || dividends.isEmpty()) {
            return;
        }
        String clean = ticker.trim().toUpperCase(Locale.ROOT);
        String curr = (moeda == null || moeda.isBlank()) ? "BRL" : moeda.trim().toUpperCase(Locale.ROOT);
        String nowIso = Instant.now().toString();
        String sql = """
                INSERT INTO dividend_history (ticker, pay_date, amount, moeda, event_type, provider, fetched_at)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(ticker, pay_date, event_type) DO UPDATE SET
                    amount = excluded.amount,
                    moeda = excluded.moeda,
                    provider = excluded.provider,
                    fetched_at = excluded.fetched_at
                """;
        List<Object[]> batch = new ArrayList<>(dividends.size());
        for (DividendPoint d : dividends) {
            if (d.date() == null || d.amount() == null || d.amount().signum() <= 0) {
                continue;
            }
            if (!d.date().matches("^\\d{4}-\\d{2}-\\d{2}$")) {
                continue;
            }
            batch.add(new Object[]{clean, d.date(), d.amount().doubleValue(), curr, "DIVIDENDO", provider, nowIso});
        }
        if (!batch.isEmpty()) {
            synchronized (writeLock) {
                jdbc.batchUpdate(sql, batch);
            }
        }
    }
}
