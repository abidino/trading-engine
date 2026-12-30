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

/** A simulated fill. {@code price} already includes slippage. */
@Getter
@Setter
@Entity
@Table(name = "trade")
public class Trade {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TradeSide side;

    @Column(nullable = false)
    private BigDecimal quantity;

    @Column(nullable = false)
    private BigDecimal price;

    @Column(nullable = false)
    private BigDecimal notional;

    @Column(name = "slippage_cost", nullable = false)
    private BigDecimal slippageCost = BigDecimal.ZERO;

    /** Flat broker fee paid on this fill. */
    @Column(nullable = false)
    private BigDecimal commission = BigDecimal.ZERO;

    /** Only on sells: proceeds minus commission minus the cost basis (incl. buy commission) of the shares sold. */
    @Column(name = "realized_pnl")
    private BigDecimal realizedPnl;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private TradeReason reason;

    @Column(name = "decision_id")
    private UUID decisionId;

    @Column(name = "cycle_id")
    private UUID cycleId;

    @Column(name = "executed_at", nullable = false)
    private Instant executedAt;
}
