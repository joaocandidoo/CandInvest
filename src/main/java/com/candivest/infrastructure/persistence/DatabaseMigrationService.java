package com.candivest.infrastructure.persistence;

import jakarta.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

// Migra bancos SQLite existentes preservando a carteira original vinculada ao usuario padrao (id = 1).
@Component
public class DatabaseMigrationService {

    public static final String DEFAULT_DEMO_LOGIN = "demo@candinvest.com";
    public static final String DEFAULT_DEMO_NAME = "Investidor Demo";
    public static final String DEFAULT_DEMO_PASS = "candinvest123";

    private final JdbcTemplate jdbc;
    private final BCryptPasswordEncoder passwordEncoder = new BCryptPasswordEncoder(10);
    private boolean initialized = false;

    public DatabaseMigrationService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @PostConstruct
    @Transactional
    public synchronized void ensureInitialized() {
        if (initialized) {
            return;
        }
        configureSqlitePragmas();
        ensureDefaultUser();
        migrateTradesTableIfLegacy();
        ensureColumnExists("trades", "moeda", "TEXT NOT NULL DEFAULT 'BRL'");
        ensureColumnExists("asset_fundamentals", "missing_fields", "TEXT NOT NULL DEFAULT ''");
        ensureColumnExists("asset_fundamentals", "moeda", "TEXT NOT NULL DEFAULT 'BRL'");
        ensureColumnExists("market_catalog", "moeda", "TEXT NOT NULL DEFAULT 'BRL'");
        ensureColumnExists("market_catalog", "tags", "TEXT NOT NULL DEFAULT ''");

        List<String> fundCols = jdbc.query("PRAGMA table_info(asset_fundamentals)",
                (rs, i) -> rs.getString("name").toLowerCase(Locale.ROOT));
        // Invalida registros antigos em cache ao vivo que ficaram sem DIV_LIQ_EBITDA para recalculo com o novo parser.
        if (!fundCols.isEmpty()) {
            jdbc.update("""
                    DELETE FROM asset_fundamentals
                    WHERE missing_fields LIKE '%DIV_LIQ_EBITDA%'
                      AND (data_source LIKE '%Fundamentus%' OR data_source LIKE '%Brapi%' OR data_source LIKE '%Yahoo%')
                    """);
        }
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_trades_user_ticker_date ON trades (user_id, ticker, trade_date)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_price_history_ticker_date ON price_history (ticker, trade_date)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_dividend_history_ticker_date ON dividend_history (ticker, pay_date)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_portfolio_tx_user_date ON portfolio_transactions (user_id, data_operacao DESC, id DESC)");
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_portfolio_tx_user_ticker ON portfolio_transactions (user_id, ticker, data_operacao ASC)");
        ensureNoticiasCacheTable();
        backfillPortfolioTransactionsIfEmpty();
        initialized = true;
    }

    private void ensureNoticiasCacheTable() {
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS noticias_cache (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    chave TEXT NOT NULL,
                    titulo TEXT NOT NULL,
                    fonte TEXT NOT NULL DEFAULT '',
                    url TEXT NOT NULL,
                    resumo TEXT NOT NULL DEFAULT '',
                    publicado_em TEXT NOT NULL,
                    coletado_em TEXT NOT NULL
                )
                """);
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_noticias_cache_chave_coletado ON noticias_cache (chave, coletado_em)");
    }

    private void ensureColumnExists(String table, String column, String definition) {
        List<String> cols = jdbc.query("PRAGMA table_info(" + table + ")",
                (rs, i) -> rs.getString("name").toLowerCase(Locale.ROOT));
        if (!cols.isEmpty() && !cols.contains(column.toLowerCase(Locale.ROOT))) {
            jdbc.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + definition);
        }
    }

    public void backfillPortfolioTransactionsIfEmpty() {
        Integer txCount = jdbc.queryForObject("SELECT COUNT(*) FROM portfolio_transactions", Integer.class);
        if (txCount != null && txCount > 0) {
            return;
        }
        Integer tradesCount = jdbc.queryForObject(
                "SELECT COUNT(*) FROM trades WHERE operation_type IN ('COMPRA','VENDA')",
                Integer.class
        );
        if (tradesCount == null || tradesCount == 0) {
            return;
        }
        List<Object[]> rows = jdbc.query(
                """
                SELECT user_id, ticker, operation_type, asset_type, COALESCE(moeda, 'BRL') AS moeda,
                       quantity, unit_price, fees, trade_date, COALESCE(source, 'MIGRACAO') AS source
                FROM trades
                WHERE operation_type IN ('COMPRA','VENDA')
                ORDER BY trade_date ASC, id ASC
                """,
                (rs, i) -> {
                    String ticker = rs.getString("ticker");
                    com.candivest.domain.model.AssetType at = com.candivest.domain.model.AssetType.valueOf(rs.getString("asset_type"));
                    String tipoAtivo = com.candivest.domain.model.TipoAtivo.classify(ticker, at).name();
                    String moeda = rs.getString("moeda");
                    if (moeda == null || moeda.isBlank()) {
                        moeda = at.isGlobal() ? "USD" : "BRL";
                    }
                    return new Object[]{
                            rs.getLong("user_id"),
                            ticker,
                            rs.getString("operation_type"),
                            tipoAtivo,
                            moeda,
                            rs.getDouble("quantity"),
                            rs.getDouble("unit_price"),
                            rs.getDouble("fees"),
                            rs.getString("trade_date"),
                            rs.getString("source")
                    };
                }
        );
        if (!rows.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO portfolio_transactions
                    (user_id, ticker, tipo_operacao, tipo_ativo, moeda, quantidade, preco_unitario, taxas, data_operacao, observacao)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """, rows);
        }
    }

    private void configureSqlitePragmas() {
        try {
            jdbc.execute("PRAGMA busy_timeout=10000");
            jdbc.query("PRAGMA journal_mode=WAL", (rs, i) -> rs.getString(1));
            jdbc.execute("PRAGMA synchronous=NORMAL");
        } catch (Exception ignored) {
            // Bancos em memoria nos testes podem ignorar WAL sem prejuizo.
        }
    }

    public BCryptPasswordEncoder passwordEncoder() {
        return passwordEncoder;
    }

    private void ensureDefaultUser() {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM users", Integer.class);
        if (count == null || count == 0) {
            jdbc.update(
                    "INSERT INTO users (id, name, login, password_hash, created_at) VALUES (1, ?, ?, ?, ?)",
                    DEFAULT_DEMO_NAME,
                    DEFAULT_DEMO_LOGIN,
                    passwordEncoder.encode(DEFAULT_DEMO_PASS),
                    Instant.now().toString()
            );
        }
    }

    private void migrateTradesTableIfLegacy() {
        List<String> columns = jdbc.query(
                "PRAGMA table_info(trades)",
                (rs, i) -> rs.getString("name").toLowerCase(Locale.ROOT)
        );
        if (columns.isEmpty()) {
            return;
        }

        boolean hasUserIdColumn = columns.contains("user_id");
        List<String> ddlList = jdbc.query(
                "SELECT sql FROM sqlite_master WHERE type = 'table' AND name = 'trades'",
                (rs, i) -> rs.getString("sql")
        );
        String ddl = ddlList.isEmpty() || ddlList.get(0) == null ? "" : ddlList.get(0).toLowerCase(Locale.ROOT);
        boolean hasUserScopedUnique = ddl.contains("unique") && ddl.contains("user_id, trade_date");

        if (hasUserIdColumn && hasUserScopedUnique) {
            return;
        }

        long defaultUserId = resolveDefaultUserId();

        jdbc.execute("DROP INDEX IF EXISTS idx_trades_ticker_date");
        jdbc.execute("DROP INDEX IF EXISTS idx_trades_user_ticker_date");
        jdbc.execute("ALTER TABLE trades RENAME TO trades_legacy_v1");

        jdbc.execute("""
                CREATE TABLE trades (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    user_id INTEGER NOT NULL DEFAULT 1,
                    trade_date TEXT NOT NULL,
                    ticker TEXT NOT NULL,
                    asset_type TEXT NOT NULL,
                    operation_type TEXT NOT NULL,
                    quantity REAL NOT NULL CHECK (quantity > 0),
                    unit_price REAL NOT NULL CHECK (unit_price >= 0),
                    fees REAL NOT NULL DEFAULT 0 CHECK (fees >= 0),
                    source TEXT NOT NULL DEFAULT 'CSV_B3',
                    moeda TEXT NOT NULL DEFAULT 'BRL',
                    UNIQUE(user_id, trade_date, ticker, operation_type, quantity, unit_price, fees)
                )
                """);

        if (hasUserIdColumn) {
            jdbc.execute("""
                    INSERT OR IGNORE INTO trades (id, user_id, trade_date, ticker, asset_type, operation_type, quantity, unit_price, fees, source)
                    SELECT id, COALESCE(user_id, 1), trade_date, ticker, asset_type, operation_type, quantity, unit_price, fees, source
                    FROM trades_legacy_v1
                    """);
        } else {
            jdbc.update("""
                    INSERT OR IGNORE INTO trades (id, user_id, trade_date, ticker, asset_type, operation_type, quantity, unit_price, fees, source)
                    SELECT id, ?, trade_date, ticker, asset_type, operation_type, quantity, unit_price, fees, source
                    FROM trades_legacy_v1
                    """, defaultUserId);
        }

        jdbc.execute("DROP TABLE trades_legacy_v1");
    }

    public long resolveDefaultUserId() {
        List<Long> ids = jdbc.query(
                "SELECT id FROM users ORDER BY id ASC LIMIT 1",
                (rs, i) -> rs.getLong("id")
        );
        return ids.isEmpty() ? 1L : ids.get(0);
    }
}
