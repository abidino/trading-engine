package com.trading.market;

import com.trading.market.model.Fundamentals;

/** Company profile, metrics, analyst consensus and next earnings date (Finnhub). */
public interface FundamentalsProvider {

    Fundamentals fundamentals(String symbol);
}
