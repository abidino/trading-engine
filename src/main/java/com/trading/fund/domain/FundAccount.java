package com.trading.fund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

/** The fund: starting capital, free cash, the high-water mark and the benchmark anchor. */
@Getter
@Setter
@Entity
@Table(name = "fund_account")
public class FundAccount {

    public static final long SINGLETON_ID = 1L;

    @Id
    private Long id = SINGLETON_ID;

    @Column(name = "starting_cash", nullable = false)
    private BigDecimal startingCash;

    @Column(nullable = false)
    private BigDecimal cash;

    @Column(name = "peak_equity", nullable = false)
    private BigDecimal peakEquity;

    @Column(name = "benchmark_symbol", nullable = false)
    private String benchmarkSymbol;

    /** Benchmark price on the fund's first valuation; null until then. */
    @Column(name = "benchmark_start_price")
    private BigDecimal benchmarkStartPrice;

    @Column(name = "inception_at", nullable = false)
    private Instant inceptionAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
