package com.trading.market.model;

import java.time.LocalDate;

/** One daily OHLCV bar. */
public record Bar(LocalDate date, double open, double high, double low, double close, long volume) {
}
