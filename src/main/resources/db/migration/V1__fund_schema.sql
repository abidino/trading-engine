-- ============================================================================
-- Autonomous paper-trading fund — initial schema.
-- The legacy decision-support tables are dropped: the fund starts from a clean slate.
-- ============================================================================

DROP TABLE IF EXISTS alert_logs CASCADE;
DROP TABLE IF EXISTS triggered_alerts CASCADE;
DROP TABLE IF EXISTS decision_records CASCADE;
DROP TABLE IF EXISTS discovery_filters CASCADE;
DROP TABLE IF EXISTS discovery_candidates CASCADE;
DROP TABLE IF EXISTS discovery_candidate_entity CASCADE;
DROP TABLE IF EXISTS discovery_dismissals CASCADE;
DROP TABLE IF EXISTS dismissed_ticker_entity CASCADE;
DROP TABLE IF EXISTS intraday_quotes CASCADE;
DROP TABLE IF EXISTS job_execution_logs CASCADE;
DROP TABLE IF EXISTS news_tags CASCADE;
DROP TABLE IF EXISTS news_tag_entity CASCADE;
DROP TABLE IF EXISTS news_articles CASCADE;
DROP TABLE IF EXISTS news_article_entity CASCADE;
DROP TABLE IF EXISTS portfolio_transactions CASCADE;
DROP TABLE IF EXISTS portfolio_positions CASCADE;
DROP TABLE IF EXISTS price_candles CASCADE;
DROP TABLE IF EXISTS social_signals CASCADE;
DROP TABLE IF EXISTS technical_signals CASCADE;
DROP TABLE IF EXISTS technical_trend_analyses CASCADE;
DROP TABLE IF EXISTS trend_analysis_entity CASCADE;
DROP TABLE IF EXISTS watchlist_items CASCADE;

-- The fund itself (single row).
CREATE TABLE fund_account (
    id                    BIGINT PRIMARY KEY,
    starting_cash         NUMERIC(20, 4)  NOT NULL,
    cash                  NUMERIC(20, 4)  NOT NULL,
    peak_equity           NUMERIC(20, 4)  NOT NULL,
    benchmark_symbol      VARCHAR(16)     NOT NULL,
    benchmark_start_price NUMERIC(20, 6),
    inception_at          TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at            TIMESTAMP WITH TIME ZONE NOT NULL
);

-- One run of the fund: a decision cycle, risk check, daily close or weekly review.
CREATE TABLE fund_cycle (
    id                UUID PRIMARY KEY,
    cycle_type        VARCHAR(24)  NOT NULL,
    slot_key          VARCHAR(64),
    trigger_source    VARCHAR(16)  NOT NULL,
    status            VARCHAR(16)  NOT NULL,
    started_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at       TIMESTAMP WITH TIME ZONE,
    summary           TEXT,
    error             TEXT,
    llm_calls         INTEGER      NOT NULL DEFAULT 0,
    prompt_tokens     BIGINT       NOT NULL DEFAULT 0,
    completion_tokens BIGINT       NOT NULL DEFAULT 0,
    cost_usd          NUMERIC(12, 6) NOT NULL DEFAULT 0,
    CONSTRAINT uq_fund_cycle_slot UNIQUE (slot_key)
);
CREATE INDEX ix_fund_cycle_started ON fund_cycle (started_at);

-- Every LLM call made by any agent, with the full prompt and answer.
CREATE TABLE agent_call (
    id                UUID PRIMARY KEY,
    cycle_id          UUID,
    agent             VARCHAR(32)  NOT NULL,
    symbol            VARCHAR(16),
    provider          VARCHAR(32),
    model             VARCHAR(64),
    system_prompt     TEXT,
    user_prompt       TEXT,
    response          TEXT,
    success           BOOLEAN      NOT NULL,
    error             TEXT,
    prompt_tokens     INTEGER      NOT NULL DEFAULT 0,
    completion_tokens INTEGER      NOT NULL DEFAULT 0,
    cost_usd          NUMERIC(12, 6) NOT NULL DEFAULT 0,
    latency_ms        BIGINT       NOT NULL DEFAULT 0,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_agent_call_cycle ON agent_call (cycle_id);

-- Structured output of the analyst agents (one row per symbol per analyst per cycle).
CREATE TABLE analyst_report (
    id            UUID PRIMARY KEY,
    cycle_id      UUID         NOT NULL,
    agent_call_id UUID,
    agent         VARCHAR(32)  NOT NULL,
    symbol        VARCHAR(16)  NOT NULL,
    stance        VARCHAR(16),
    score         INTEGER,
    conviction    NUMERIC(6, 4),
    summary       TEXT,
    payload       TEXT,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_analyst_report_cycle ON analyst_report (cycle_id);
CREATE INDEX ix_analyst_report_symbol ON analyst_report (symbol, created_at);

-- Stocks the scout is tracking as buy candidates.
CREATE TABLE candidate (
    id              UUID PRIMARY KEY,
    symbol          VARCHAR(16)  NOT NULL,
    status          VARCHAR(16)  NOT NULL,
    sources         VARCHAR(256),
    scout_score     INTEGER,
    scout_thesis    TEXT,
    metrics         TEXT,
    first_seen_at   TIMESTAMP WITH TIME ZONE NOT NULL,
    last_scouted_at TIMESTAMP WITH TIME ZONE NOT NULL,
    cycle_id        UUID,
    CONSTRAINT uq_candidate_symbol UNIQUE (symbol)
);

-- Open positions.
CREATE TABLE fund_position (
    id                UUID PRIMARY KEY,
    symbol            VARCHAR(16)    NOT NULL,
    quantity          NUMERIC(24, 8) NOT NULL,
    avg_cost          NUMERIC(20, 6) NOT NULL,
    stop_loss         NUMERIC(20, 6),
    take_profit       NUMERIC(20, 6),
    atr               NUMERIC(20, 6),
    scaled_out        BOOLEAN        NOT NULL DEFAULT FALSE,
    sector            VARCHAR(128),
    thesis            TEXT,
    entry_decision_id UUID,
    last_price        NUMERIC(20, 6),
    last_price_at     TIMESTAMP WITH TIME ZONE,
    opened_at         TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at        TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_fund_position_symbol UNIQUE (symbol)
);

-- Executed (simulated) fills.
CREATE TABLE trade (
    id            UUID PRIMARY KEY,
    symbol        VARCHAR(16)    NOT NULL,
    side          VARCHAR(8)     NOT NULL,
    quantity      NUMERIC(24, 8) NOT NULL,
    price         NUMERIC(20, 6) NOT NULL,
    notional      NUMERIC(20, 4) NOT NULL,
    slippage_cost NUMERIC(20, 4) NOT NULL DEFAULT 0,
    commission    NUMERIC(20, 4) NOT NULL DEFAULT 0,
    realized_pnl  NUMERIC(20, 4),
    reason        VARCHAR(32)    NOT NULL,
    decision_id   UUID,
    cycle_id      UUID,
    executed_at   TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_trade_executed ON trade (executed_at);
CREATE INDEX ix_trade_symbol ON trade (symbol);

-- A trade idea moving through PM -> rule checks -> risk manager -> CIO -> execution, plus its later outcome.
CREATE TABLE trade_decision (
    id                         UUID PRIMARY KEY,
    cycle_id                   UUID           NOT NULL,
    symbol                     VARCHAR(16)    NOT NULL,
    action                     VARCHAR(16)    NOT NULL,
    conviction                 NUMERIC(6, 4),
    proposed_notional          NUMERIC(20, 4),
    stop_loss                  NUMERIC(20, 6),
    take_profit                NUMERIC(20, 6),
    limit_price                NUMERIC(20, 6),
    expires_at                 TIMESTAMP WITH TIME ZONE,
    pm_thesis                  TEXT,
    rule_notes                 TEXT,
    risk_verdict               VARCHAR(16),
    risk_reason                TEXT,
    approved_notional          NUMERIC(20, 4),
    cio_verdict                VARCHAR(16),
    cio_reason                 TEXT,
    status                     VARCHAR(16)    NOT NULL,
    status_reason              TEXT,
    trade_id                   UUID,
    price_at_decision          NUMERIC(20, 6),
    benchmark_price_at_decision NUMERIC(20, 6),
    eval_price                 NUMERIC(20, 6),
    eval_benchmark_price       NUMERIC(20, 6),
    eval_return_pct            NUMERIC(12, 4),
    eval_excess_pct            NUMERIC(12, 4),
    evaluated_at               TIMESTAMP WITH TIME ZONE,
    created_at                 TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_trade_decision_cycle ON trade_decision (cycle_id);
CREATE INDEX ix_trade_decision_created ON trade_decision (created_at);
CREATE INDEX ix_trade_decision_status ON trade_decision (status);

-- End-of-day net asset value and the benchmark (buy & hold of the same starting cash).
CREATE TABLE nav_snapshot (
    id               UUID PRIMARY KEY,
    as_of_date       DATE           NOT NULL,
    cash             NUMERIC(20, 4) NOT NULL,
    positions_value  NUMERIC(20, 4) NOT NULL,
    equity           NUMERIC(20, 4) NOT NULL,
    benchmark_price  NUMERIC(20, 6),
    benchmark_equity NUMERIC(20, 4),
    created_at       TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_nav_snapshot_date UNIQUE (as_of_date)
);

-- Memos written by the CIO (per cycle, daily, weekly).
CREATE TABLE fund_memo (
    id         UUID PRIMARY KEY,
    cycle_id   UUID,
    kind       VARCHAR(16)  NOT NULL,
    title      VARCHAR(256) NOT NULL,
    body       TEXT         NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_fund_memo_created ON fund_memo (created_at);

-- Lessons learned in weekly reviews; active ones are fed back into every agent prompt.
CREATE TABLE lesson (
    id              UUID PRIMARY KEY,
    body            TEXT        NOT NULL,
    category        VARCHAR(32),
    active          BOOLEAN     NOT NULL,
    source_cycle_id UUID,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL
);

-- Non-LLM journal: rule decisions, stop-loss hits, skipped work, data problems.
CREATE TABLE fund_event (
    id         UUID PRIMARY KEY,
    cycle_id   UUID,
    severity   VARCHAR(8)   NOT NULL,
    event_type VARCHAR(48)  NOT NULL,
    symbol     VARCHAR(16),
    message    TEXT         NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX ix_fund_event_created ON fund_event (created_at);
CREATE INDEX ix_fund_event_cycle ON fund_event (cycle_id);
