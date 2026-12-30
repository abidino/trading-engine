package com.trading.market.model;

import java.time.Instant;

public record MarketClock(boolean open, Instant timestamp, Instant nextOpen, Instant nextClose) {
}
