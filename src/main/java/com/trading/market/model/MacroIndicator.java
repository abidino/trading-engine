package com.trading.market.model;

import java.time.LocalDate;

/** Latest value of a macro series (FRED), with the previous and ~1-week-earlier readings. */
public record MacroIndicator(String id, String name, LocalDate date, Double value, Double previous, Double weekAgo) {
}
