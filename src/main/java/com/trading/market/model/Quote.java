package com.trading.market.model;

import java.time.Instant;

/** Latest price snapshot of a symbol. {@code changePct} is versus the previous daily close. */
public record Quote(
        String symbol,
        double price,
        double previousClose,
        double changePct,
        double dayHigh,
        double dayLow,
        long dayVolume,
        Instant asOf) {
}
