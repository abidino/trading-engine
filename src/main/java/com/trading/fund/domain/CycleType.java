package com.trading.fund.domain;

public enum CycleType {
    /** Full multi-agent run: scout (morning), analysts, PM, risk, CIO, execution. */
    DECISION,
    /** Rule-based stop-loss / take-profit / trailing-stop check, no LLM. */
    RISK_CHECK,
    /** End-of-day valuation, benchmark, decision outcome evaluation and the CIO's daily memo. */
    DAILY_CLOSE,
    /** CIO post-mortem of the week's decisions that produces lessons for future prompts. */
    WEEKLY_REVIEW
}
