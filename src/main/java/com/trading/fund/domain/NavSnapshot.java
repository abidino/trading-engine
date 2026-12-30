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
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** End-of-day fund value next to what the same starting cash in the benchmark would be worth. */
@Getter
@Setter
@Entity
@Table(name = "nav_snapshot")
public class NavSnapshot {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "as_of_date", nullable = false)
    private LocalDate asOfDate;

    @Column(nullable = false)
    private BigDecimal cash;

    @Column(name = "positions_value", nullable = false)
    private BigDecimal positionsValue;

    @Column(nullable = false)
    private BigDecimal equity;

    @Column(name = "benchmark_price")
    private BigDecimal benchmarkPrice;

    @Column(name = "benchmark_equity")
    private BigDecimal benchmarkEquity;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
