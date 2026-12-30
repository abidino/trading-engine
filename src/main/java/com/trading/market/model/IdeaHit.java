package com.trading.market.model;

import java.util.Map;

/** A symbol surfaced by an idea source (screener, most-actives list, ...). */
public record IdeaHit(String symbol, String source, Map<String, String> attributes) {
}
