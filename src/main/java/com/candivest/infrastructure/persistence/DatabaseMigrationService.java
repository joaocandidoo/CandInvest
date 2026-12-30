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
        List<String> fundCols = jdbc.query("PRAGMA table_info(asset_fundamentals)",
                (rs, i) -> rs.getString("name").toLowerCase(Locale.ROOT));
        if (!fundCols.isEmpty() && !fundCols.contains("missing_fields")) {
            jdbc.execute("ALTER TABLE asset_fundamentals ADD COLUMN missing_fields TEXT NOT NULL DEFAULT ''");
        }
        // Invalida registros antigos em cache ao vivo que ficaram sem DIV_LIQ_EBITDA para recalculo com o novo parser.
        if (!fundCols.isEmpty()) {
            jdbc.update("""
                    DELETE FROM asset_fundamentals
                    WHERE missing_fields LIKE '%DIV_LIQ_EBITDA%'
                      AND (data_source LIKE '%Fundamentus%' OR data_source LIKE '%Brapi%' OR data_source LIKE '%Yahoo%')
                    """);
        }
        jdbc.execute("CREATE INDEX IF NOT EXISTS idx_trades_user_ticker_date ON trades (user_id, ticker, trade_date)");
        initialized = true;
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
