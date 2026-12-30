package com.trading.market.model;

import java.time.LocalDate;
import java.time.LocalTime;

/** A regular-session trading day in New York time. */
public record TradingDay(LocalDate date, LocalTime open, LocalTime close) {
}
