CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    name TEXT NOT NULL,
    login TEXT NOT NULL UNIQUE COLLATE NOCASE,
    password_hash TEXT NOT NULL,
    created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS user_sessions (
    token_hash TEXT PRIMARY KEY,
    user_id INTEGER NOT NULL,
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL,
    FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_user_sessions_user ON user_sessions (user_id);
CREATE INDEX IF NOT EXISTS idx_user_sessions_expires ON user_sessions (expires_at);

CREATE TABLE IF NOT EXISTS trades (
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
);

CREATE TABLE IF NOT EXISTS asset_fundamentals (
    ticker TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    asset_type TEXT NOT NULL,
    sector TEXT NOT NULL,
    financial_sector INTEGER NOT NULL DEFAULT 0,
    cyclical INTEGER NOT NULL DEFAULT 0,
    understands_business INTEGER NOT NULL DEFAULT 1,
    reference_price REAL NOT NULL,
    book_value_per_share REAL NOT NULL,
    eps REAL NOT NULL DEFAULT 0,
    avg_dividend_per_share REAL NOT NULL DEFAULT 0,
    dividend_yield_12m REAL NOT NULL DEFAULT 0,
    roe REAL NOT NULL DEFAULT 0,
    roe_5y_avg REAL NOT NULL DEFAULT 0,
    net_debt_to_ebitda REAL NOT NULL DEFAULT 0,
    current_ratio REAL NOT NULL DEFAULT 0,
    payout_ratio REAL NOT NULL DEFAULT 0,
    payout_above_100_two_years INTEGER NOT NULL DEFAULT 0,
    loss_in_two_of_last_three_years INTEGER NOT NULL DEFAULT 0,
    negative_ocf_with_positive_profit INTEGER NOT NULL DEFAULT 0,
    recurring_dilution INTEGER NOT NULL DEFAULT 0,
    piotroski_score INTEGER NOT NULL DEFAULT 7,
    altman_z_double_prime REAL NOT NULL DEFAULT 6.0,
    daily_liquidity REAL NOT NULL DEFAULT 0,
    vacancy_rate REAL NOT NULL DEFAULT 0,
    largest_tenant_share REAL NOT NULL DEFAULT 0,
    target_weight REAL NOT NULL DEFAULT 0.15,
    catalysts TEXT,
    risks TEXT,
    data_source TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    missing_fields TEXT NOT NULL DEFAULT '',
    moeda TEXT NOT NULL DEFAULT 'BRL'
);

CREATE TABLE IF NOT EXISTS quote_cache (
    ticker TEXT PRIMARY KEY,
    price REAL NOT NULL CHECK (price > 0),
    provider TEXT NOT NULL,
    fetched_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS ai_cache (
    cache_key TEXT PRIMARY KEY,
    operation TEXT NOT NULL,
    model TEXT NOT NULL,
    response_json TEXT NOT NULL,
    created_at TEXT NOT NULL,
    expires_at TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_ai_cache_expires ON ai_cache (expires_at);

CREATE TABLE IF NOT EXISTS qualitative_red_flags (
    ticker TEXT PRIMARY KEY,
    credit_or_tenant_noul REAL NOT NULL,
    credit_or_tenant_confidence REAL NOT NULL,
    regulatory_or_provision_noul REAL NOT NULL,
    regulatory_or_provision_confidence REAL NOT NULL,
    dilution_or_nonrecurring_noul REAL NOT NULL,
    dilution_or_nonrecurring_confidence REAL NOT NULL,
    source_document TEXT NOT NULL,
    model TEXT NOT NULL,
    evaluated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS market_catalog (
    ticker TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    tipo_ativo TEXT NOT NULL,
    asset_type TEXT NOT NULL,
    sector TEXT NOT NULL,
    price REAL NOT NULL DEFAULT 0,
    pl REAL,
    pvp REAL,
    dy_pct REAL NOT NULL DEFAULT 0,
    roe_pct REAL,
    div_liq_ebitda REAL,
    liquidez_diaria REAL NOT NULL DEFAULT 0,
    rentabilidade_anual_pct REAL NOT NULL DEFAULT 0,
    teto_aplicavel REAL,
    teto_barsi6 REAL,
    teto_ajustado_cdi REAL,
    cdi_pct REAL,
    margem_seguranca_pct REAL NOT NULL DEFAULT 0,
    spread_ntnb_pp REAL NOT NULL DEFAULT 0,
    verdict TEXT NOT NULL,
    score INTEGER NOT NULL DEFAULT 0,
    short_summary TEXT NOT NULL DEFAULT '',
    motivo_indisponibilidade TEXT,
    campos_faltantes TEXT NOT NULL DEFAULT '',
    fonte_dados TEXT NOT NULL,
    updated_at TEXT NOT NULL,
    moeda TEXT NOT NULL DEFAULT 'BRL',
    tags TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_market_catalog_tipo_verdict ON market_catalog (tipo_ativo, verdict, score DESC);
CREATE INDEX IF NOT EXISTS idx_market_catalog_verdict_score ON market_catalog (verdict, score DESC);
CREATE INDEX IF NOT EXISTS idx_market_catalog_tipo_asset ON market_catalog (tipo_ativo, asset_type, verdict, score DESC);

CREATE TABLE IF NOT EXISTS fx_rates (
    pair TEXT NOT NULL,
    rate_date TEXT NOT NULL,
    rate REAL NOT NULL CHECK (rate > 0),
    provider TEXT NOT NULL,
    fetched_at TEXT NOT NULL,
    PRIMARY KEY (pair, rate_date)
);

CREATE TABLE IF NOT EXISTS price_history (
    ticker TEXT NOT NULL,
    trade_date TEXT NOT NULL,
    close_price REAL NOT NULL CHECK (close_price > 0),
    moeda TEXT NOT NULL DEFAULT 'BRL',
    provider TEXT NOT NULL,
    fetched_at TEXT NOT NULL,
    PRIMARY KEY (ticker, trade_date)
);

CREATE INDEX IF NOT EXISTS idx_price_history_ticker_date ON price_history (ticker, trade_date);

CREATE TABLE IF NOT EXISTS dividend_history (
    ticker TEXT NOT NULL,
    pay_date TEXT NOT NULL,
    amount REAL NOT NULL CHECK (amount > 0),
    moeda TEXT NOT NULL DEFAULT 'BRL',
    event_type TEXT NOT NULL DEFAULT 'DIVIDENDO',
    provider TEXT NOT NULL,
    fetched_at TEXT NOT NULL,
    PRIMARY KEY (ticker, pay_date, event_type)
);

CREATE INDEX IF NOT EXISTS idx_dividend_history_ticker_date ON dividend_history (ticker, pay_date);

CREATE TABLE IF NOT EXISTS portfolio_transactions (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL DEFAULT 1,
    ticker TEXT NOT NULL,
    tipo_operacao TEXT NOT NULL CHECK (tipo_operacao IN ('COMPRA','VENDA')),
    tipo_ativo TEXT NOT NULL,
    moeda TEXT NOT NULL DEFAULT 'BRL',
    quantidade REAL NOT NULL CHECK (quantidade > 0),
    preco_unitario REAL NOT NULL CHECK (preco_unitario >= 0),
    taxas REAL NOT NULL DEFAULT 0 CHECK (taxas >= 0),
    data_operacao TEXT NOT NULL,
    observacao TEXT NOT NULL DEFAULT ''
);

CREATE INDEX IF NOT EXISTS idx_portfolio_tx_user_date ON portfolio_transactions (user_id, data_operacao DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_portfolio_tx_user_ticker ON portfolio_transactions (user_id, ticker, data_operacao ASC);

CREATE TABLE IF NOT EXISTS allocation_targets (
    user_id INTEGER NOT NULL DEFAULT 1,
    classe TEXT NOT NULL,
    percentual_alvo REAL NOT NULL CHECK (percentual_alvo >= 0 AND percentual_alvo <= 100),
    updated_at TEXT NOT NULL,
    PRIMARY KEY (user_id, classe)
);

CREATE TABLE IF NOT EXISTS noticias_cache (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    chave TEXT NOT NULL,
    titulo TEXT NOT NULL,
    fonte TEXT NOT NULL DEFAULT '',
    url TEXT NOT NULL,
    resumo TEXT NOT NULL DEFAULT '',
    publicado_em TEXT NOT NULL,
    coletado_em TEXT NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_noticias_cache_chave_coletado ON noticias_cache (chave, coletado_em);
