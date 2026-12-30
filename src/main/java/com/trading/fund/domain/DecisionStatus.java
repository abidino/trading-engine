package com.trading.fund.domain;

public enum DecisionStatus {
    /** Proposed, still moving through the review chain. */
    PROPOSED,
    /** Filled. */
    EXECUTED,
    /** Blocked by a hard rule, the risk manager or the CIO. */
    REJECTED,
    /** Approved but not executed (market closed, no price, nothing to do). */
    SKIPPED,
    /** Execution threw an error. */
    FAILED,
    /** HOLD — recorded for the journal and outcome evaluation, nothing to execute. */
    HOLD,
    /**
     * Resting order: an approved buy limit waiting for its price, or a sale the pre-open check planned
     * for the first regular-session price.
     */
    PENDING,
    /** Resting limit order that was never filled before it lapsed. */
    EXPIRED,
    /** Resting limit order replaced by a newer decision cycle. */
    CANCELLED
}
