package com.trading.fund.domain;

public enum CycleType {
    /** Full multi-agent run: scout (morning), analysts, PM, risk, CIO, execution. */
    DECISION,
    /**
     * Before the open: reads overnight news, earnings and pre-market prices for every holding and plans
     * the open (sell at the open, tighten the stop, or hold). It never trades itself; a planned sale fills
     * at the first regular-session price.
     */
    PRE_OPEN,
    /** Rule-based stop-loss / take-profit / trailing-stop check, no LLM. */
    RISK_CHECK,
    /** End-of-day valuation, benchmark, decision outcome evaluation and the CIO's daily memo. */
    DAILY_CLOSE,
    /** CIO post-mortem of the week's decisions that produces lessons for future prompts. */
    WEEKLY_REVIEW
}
