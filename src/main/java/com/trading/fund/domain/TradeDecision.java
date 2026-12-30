package com.trading.fund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One trade idea and everything that happened to it: the PM's proposal, the hard-rule notes,
 * the risk manager's verdict, the CIO's verdict, execution, and later the measured outcome.
 */
@Getter
@Setter
@Entity
@Table(name = "trade_decision")
public class TradeDecision {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "cycle_id", nullable = false)
    private UUID cycleId;

    @Column(nullable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TradeAction action;

    private BigDecimal conviction;

    /** Share of the position to sell (0..1] for a planned sale; null for buys. */
    @Column(name = "sell_fraction")
    private BigDecimal sellFraction;

    @Column(name = "proposed_notional")
    private BigDecimal proposedNotional;

    @Column(name = "stop_loss")
    private BigDecimal stopLoss;

    @Column(name = "take_profit")
    private BigDecimal takeProfit;

    /** Buy limit: when set and the market is above it, the order rests until the price comes down. */
    @Column(name = "limit_price")
    private BigDecimal limitPrice;

    /** When a resting limit order lapses. */
    @Column(name = "expires_at")
    private Instant expiresAt;

    @Column(name = "pm_thesis")
    private String pmThesis;

    /** What the hard risk rules changed or blocked, human readable. */
    @Column(name = "rule_notes")
    private String ruleNotes;

    @Column(name = "risk_verdict")
    private String riskVerdict;

    @Column(name = "risk_reason")
    private String riskReason;

    @Column(name = "approved_notional")
    private BigDecimal approvedNotional;

    @Column(name = "cio_verdict")
    private String cioVerdict;

    @Column(name = "cio_reason")
    private String cioReason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private DecisionStatus status;

    @Column(name = "status_reason")
    private String statusReason;

    @Column(name = "trade_id")
    private UUID tradeId;

    @Column(name = "price_at_decision")
    private BigDecimal priceAtDecision;

    @Column(name = "benchmark_price_at_decision")
    private BigDecimal benchmarkPriceAtDecision;

    @Column(name = "eval_price")
    private BigDecimal evalPrice;

    @Column(name = "eval_benchmark_price")
    private BigDecimal evalBenchmarkPrice;

    /** Symbol return since the decision, in %. */
    @Column(name = "eval_return_pct")
    private BigDecimal evalReturnPct;

    /** Symbol return minus benchmark return since the decision, in percentage points. */
    @Column(name = "eval_excess_pct")
    private BigDecimal evalExcessPct;

    @Column(name = "evaluated_at")
    private Instant evaluatedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
