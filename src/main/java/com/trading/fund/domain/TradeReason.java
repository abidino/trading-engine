package com.trading.fund.domain;

public enum TradeReason {
    /** Decided by the agents in a decision cycle. */
    STRATEGY,
    /** Price fell to the stop-loss. */
    STOP_LOSS,
    /** First take-profit hit: half the position sold. */
    TAKE_PROFIT,
    /** Trailing stop (raised stop after a gain) hit. */
    TRAILING_STOP,
    /** Sale planned by the pre-open check, filled at the first regular-session price. */
    PRE_OPEN_PLAN,
    /** Fund-level drawdown circuit breaker. */
    RISK_LIQUIDATION
}
