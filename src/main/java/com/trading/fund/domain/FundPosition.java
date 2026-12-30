package com.trading.fund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/** An open long position (fractional quantities allowed). */
@Getter
@Setter
@Entity
@Table(name = "fund_position")
public class FundPosition {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String symbol;

    @Column(nullable = false)
    private BigDecimal quantity;

    @Column(name = "avg_cost", nullable = false)
    private BigDecimal avgCost;

    @Column(name = "stop_loss")
    private BigDecimal stopLoss;

    @Column(name = "take_profit")
    private BigDecimal takeProfit;

    /** ATR(14) at entry, used for the trailing stop. */
    private BigDecimal atr;

    /** True once half the position was sold at the take-profit level. */
    @Column(name = "scaled_out", nullable = false)
    private boolean scaledOut;

    private String sector;
    private String thesis;

    @Column(name = "entry_decision_id")
    private UUID entryDecisionId;

    @Column(name = "last_price")
    private BigDecimal lastPrice;

    @Column(name = "last_price_at")
    private Instant lastPriceAt;

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    public BigDecimal markPrice() {
        return lastPrice != null && lastPrice.signum() > 0 ? lastPrice : avgCost;
    }

    public BigDecimal marketValue() {
        return quantity.multiply(markPrice()).setScale(4, RoundingMode.HALF_UP);
    }

    public BigDecimal costBasis() {
        return quantity.multiply(avgCost).setScale(4, RoundingMode.HALF_UP);
    }

    public BigDecimal unrealizedPnl() {
        return marketValue().subtract(costBasis());
    }

    public double unrealizedPnlPct() {
        return avgCost.signum() == 0 ? 0.0
                : (markPrice().doubleValue() / avgCost.doubleValue() - 1.0) * 100.0;
    }
}
