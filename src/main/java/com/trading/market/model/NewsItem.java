package com.trading.market.model;

import java.time.Instant;
import java.util.List;

public record NewsItem(Instant publishedAt, String headline, String summary, String source, List<String> symbols) {
}
