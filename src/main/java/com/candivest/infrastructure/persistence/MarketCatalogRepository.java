package com.candivest.infrastructure.persistence;

import com.candivest.domain.model.AssetType;
import com.candivest.domain.model.MarketCatalogItem;
import com.candivest.domain.model.TipoAtivo;
import com.candivest.domain.model.Verdict;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

@Repository
public class MarketCatalogRepository {

    private final JdbcTemplate jdbc;
    private final Object writeLock = new Object();

    public MarketCatalogRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public int count() {
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM market_catalog", Integer.class);
        return total == null ? 0 : total;
    }

    public boolean hasStaleGlobalValuation() {
        Integer stale = jdbc.queryForObject(
                "SELECT COUNT(*) FROM market_catalog WHERE tipo_ativo = 'GLOBAL' AND (teto_aplicavel IS NOT NULL OR margem_seguranca_pct < -50)",
                Integer.class
        );
        return stale != null && stale > 0;
    }

    public Optional<MarketCatalogItem> findByTicker(String ticker) {
        if (ticker == null || ticker.isBlank()) {
            return Optional.empty();
        }
        List<MarketCatalogItem> rows = jdbc.query(
                "SELECT * FROM market_catalog WHERE ticker = ?",
                this::mapRow,
                ticker.trim().toUpperCase(Locale.ROOT)
        );
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
    }

    public Optional<String> findLastUpdatedAt() {
        List<String> rows = jdbc.query(
                "SELECT MAX(updated_at) FROM market_catalog",
                (rs, i) -> rs.getString(1)
        );
        return rows.isEmpty() || rows.get(0) == null ? Optional.empty() : Optional.of(rows.get(0));
    }

    @Transactional
    public void upsertBatch(Collection<MarketCatalogItem> items) {
        if (items == null || items.isEmpty()) {
            return;
        }
        String sql = """
                INSERT INTO market_catalog (
                    ticker, name, tipo_ativo, asset_type, sector, price, pl, pvp, dy_pct, roe_pct,
                    div_liq_ebitda, liquidez_diaria, rentabilidade_anual_pct, teto_aplicavel, teto_barsi6,
                    teto_ajustado_cdi, cdi_pct, margem_seguranca_pct, spread_ntnb_pp, verdict, score,
                    short_summary, motivo_indisponibilidade, campos_faltantes, fonte_dados, updated_at, moeda
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT(ticker) DO UPDATE SET
                    name = excluded.name,
                    tipo_ativo = excluded.tipo_ativo,
                    asset_type = excluded.asset_type,
                    sector = excluded.sector,
                    price = excluded.price,
                    pl = excluded.pl,
                    pvp = excluded.pvp,
                    dy_pct = excluded.dy_pct,
                    roe_pct = excluded.roe_pct,
                    div_liq_ebitda = excluded.div_liq_ebitda,
                    liquidez_diaria = excluded.liquidez_diaria,
                    rentabilidade_anual_pct = excluded.rentabilidade_anual_pct,
                    teto_aplicavel = excluded.teto_aplicavel,
                    teto_barsi6 = excluded.teto_barsi6,
                    teto_ajustado_cdi = excluded.teto_ajustado_cdi,
                    cdi_pct = excluded.cdi_pct,
                    margem_seguranca_pct = excluded.margem_seguranca_pct,
                    spread_ntnb_pp = excluded.spread_ntnb_pp,
                    verdict = excluded.verdict,
                    score = excluded.score,
                    short_summary = excluded.short_summary,
                    motivo_indisponibilidade = excluded.motivo_indisponibilidade,
                    campos_faltantes = excluded.campos_faltantes,
                    fonte_dados = excluded.fonte_dados,
                    updated_at = excluded.updated_at,
                    moeda = excluded.moeda
                """;
        List<MarketCatalogItem> list = new ArrayList<>(items);
        synchronized (writeLock) {
            jdbc.batchUpdate(sql, list, 200, (ps, item) -> {
                ps.setString(1, item.ticker());
                ps.setString(2, item.name());
                ps.setString(3, item.tipoAtivo().name());
                ps.setString(4, item.assetType().name());
                ps.setString(5, item.sector());
                ps.setDouble(6, toDouble(item.price()));
                setNullableDouble(ps, 7, item.pl());
                setNullableDouble(ps, 8, item.pvp());
                ps.setDouble(9, toDouble(item.dyPct()));
                setNullableDouble(ps, 10, item.roePct());
                setNullableDouble(ps, 11, item.divLiqEbitda());
                ps.setDouble(12, toDouble(item.liquidezDiaria()));
                ps.setDouble(13, toDouble(item.rentabilidadeAnualPct()));
                setNullableDouble(ps, 14, item.tetoAplicavel());
                setNullableDouble(ps, 15, item.tetoBarsi6());
                setNullableDouble(ps, 16, item.tetoAjustadoCdi());
                setNullableDouble(ps, 17, item.cdiPct());
                ps.setDouble(18, toDouble(item.margemSegurancaPct()));
                ps.setDouble(19, toDouble(item.spreadNtnbPp()));
                ps.setString(20, item.verdict().name());
                ps.setInt(21, item.score());
                ps.setString(22, item.shortSummary() == null ? "" : item.shortSummary());
                ps.setString(23, item.motivoIndisponibilidade());
                ps.setString(24, String.join(",", item.camposFaltantes()));
                ps.setString(25, item.fonteDados());
                ps.setString(26, item.updatedAt());
                ps.setString(27, item.moeda());
            });
        }
    }

    public List<MarketCatalogItem> queryFiltered(
            Set<TipoAtivo> tipos,
            Set<Verdict> verdicts,
            String setor,
            String busca,
            String ordenarPor,
            int limit,
            int offset
    ) {
        StringBuilder sql = new StringBuilder("SELECT * FROM market_catalog WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendWhere(sql, params, tipos, verdicts, setor, busca);
        sql.append(" ORDER BY ").append(orderByClause(ordenarPor));
        if (limit > 0) {
            sql.append(" LIMIT ? OFFSET ?");
            params.add(limit);
            params.add(Math.max(0, offset));
        }
        return jdbc.query(sql.toString(), this::mapRow, params.toArray());
    }

    public int countFiltered(Set<TipoAtivo> tipos, Set<Verdict> verdicts, String setor, String busca) {
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM market_catalog WHERE 1=1");
        List<Object> params = new ArrayList<>();
        appendWhere(sql, params, tipos, verdicts, setor, busca);
        Integer total = jdbc.queryForObject(sql.toString(), Integer.class, params.toArray());
        return total == null ? 0 : total;
    }

    public Map<String, Long> countByTipoAtivo() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (TipoAtivo t : TipoAtivo.values()) {
            result.put(t.name(), 0L);
        }
        jdbc.query("SELECT tipo_ativo, COUNT(*) AS cnt FROM market_catalog GROUP BY tipo_ativo", rs -> {
            result.put(rs.getString("tipo_ativo"), rs.getLong("cnt"));
        });
        return result;
    }

    public Map<String, Long> countByVerdict() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Verdict v : Verdict.values()) {
            result.put(v.name(), 0L);
        }
        jdbc.query("SELECT verdict, COUNT(*) AS cnt FROM market_catalog GROUP BY verdict", rs -> {
            result.put(rs.getString("verdict"), rs.getLong("cnt"));
        });
        return result;
    }

    public List<String> listDistinctSectors() {
        return jdbc.query(
                "SELECT DISTINCT sector FROM market_catalog WHERE sector IS NOT NULL AND TRIM(sector) <> '' ORDER BY sector ASC",
                (rs, i) -> rs.getString(1)
        );
    }

    private void appendWhere(
            StringBuilder sql,
            List<Object> params,
            Set<TipoAtivo> tipos,
            Set<Verdict> verdicts,
            String setor,
            String busca
    ) {
        if (tipos != null && !tipos.isEmpty() && tipos.size() < TipoAtivo.values().length) {
            String placeholders = tipos.stream().map(t -> "?").collect(Collectors.joining(","));
            sql.append(" AND tipo_ativo IN (").append(placeholders).append(")");
            tipos.forEach(t -> params.add(t.name()));
        }
        if (verdicts != null && !verdicts.isEmpty() && verdicts.size() < Verdict.values().length) {
            String placeholders = verdicts.stream().map(v -> "?").collect(Collectors.joining(","));
            sql.append(" AND verdict IN (").append(placeholders).append(")");
            verdicts.forEach(v -> params.add(v.name()));
        }
        if (setor != null && !setor.isBlank()) {
            sql.append(" AND LOWER(sector) LIKE ?");
            params.add("%" + setor.trim().toLowerCase(Locale.ROOT) + "%");
        }
        if (busca != null && !busca.isBlank()) {
            String pattern = "%" + busca.trim().toLowerCase(Locale.ROOT) + "%";
            sql.append(" AND (LOWER(ticker) LIKE ? OR LOWER(name) LIKE ? OR LOWER(sector) LIKE ?)");
            params.add(pattern);
            params.add(pattern);
            params.add(pattern);
        }
    }

    private static String orderByClause(String ordenarPor) {
        String key = ordenarPor == null ? "SCORE" : ordenarPor.trim().toUpperCase(Locale.ROOT);
        return switch (key) {
            case "DY" -> "dy_pct DESC, score DESC, ticker ASC";
            case "MARGEM_SEGURANCA" -> "margem_seguranca_pct DESC, score DESC, ticker ASC";
            case "PVP" -> "CASE WHEN pvp IS NULL OR pvp <= 0 THEN 999999 ELSE pvp END ASC, score DESC, ticker ASC";
            case "PL" -> "CASE WHEN pl IS NULL OR pl <= 0 THEN 999999 ELSE pl END ASC, score DESC, ticker ASC";
            case "LIQUIDEZ" -> "liquidez_diaria DESC, score DESC, ticker ASC";
            case "RENTABILIDADE" -> "rentabilidade_anual_pct DESC, score DESC, ticker ASC";
            default -> "CASE verdict WHEN 'COMPRAR' THEN 0 WHEN 'AGUARDAR' THEN 1 WHEN 'CARO' THEN 2 WHEN 'INCONCLUSIVO' THEN 3 ELSE 4 END ASC, score DESC, liquidez_diaria DESC, ticker ASC";
        };
    }

    private MarketCatalogItem mapRow(ResultSet rs, int rowNum) throws SQLException {
        String missingRaw = rs.getString("campos_faltantes");
        List<String> missing = (missingRaw == null || missingRaw.isBlank())
                ? List.of()
                : Arrays.stream(missingRaw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        return new MarketCatalogItem(
                rs.getString("ticker"),
                rs.getString("name"),
                TipoAtivo.valueOf(rs.getString("tipo_ativo")),
                AssetType.valueOf(rs.getString("asset_type")),
                rs.getString("sector"),
                false,
                scale2(rs.getDouble("price")),
                nullableBd(rs, "pl"),
                nullableBd(rs, "pvp"),
                scale2(rs.getDouble("dy_pct")),
                nullableBd(rs, "roe_pct"),
                nullableBd(rs, "div_liq_ebitda"),
                scale2(rs.getDouble("liquidez_diaria")),
                scale2(rs.getDouble("rentabilidade_anual_pct")),
                nullableBd(rs, "teto_aplicavel"),
                nullableBd(rs, "teto_barsi6"),
                nullableBd(rs, "teto_ajustado_cdi"),
                nullableBd(rs, "cdi_pct"),
                scale2(rs.getDouble("margem_seguranca_pct")),
                scale2(rs.getDouble("spread_ntnb_pp")),
                Verdict.valueOf(rs.getString("verdict")),
                rs.getInt("score"),
                rs.getString("short_summary"),
                rs.getString("motivo_indisponibilidade"),
                missing,
                rs.getString("fonte_dados"),
                rs.getString("updated_at"),
                rs.getString("moeda")
        );
    }

    private static BigDecimal nullableBd(ResultSet rs, String col) throws SQLException {
        Object obj = rs.getObject(col);
        if (obj == null) return null;
        double v = ((Number) obj).doubleValue();
        if (Double.isNaN(v) || Double.isInfinite(v)) return null;
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale2(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return BigDecimal.ZERO;
        return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP);
    }

    private static double toDouble(BigDecimal bd) {
        return bd == null ? 0.0 : bd.doubleValue();
    }

    private static void setNullableDouble(java.sql.PreparedStatement ps, int idx, BigDecimal bd) throws SQLException {
        if (bd == null) {
            ps.setNull(idx, java.sql.Types.REAL);
        } else {
            ps.setDouble(idx, bd.doubleValue());
        }
    }
}
