package com.trading.fund.engine;

import java.math.BigDecimal;
import java.util.List;

/** Point-in-time valuation of the fund. Percentages are in % units. */
public record FundSnapshot(
        BigDecimal startingCash,
        BigDecimal cash,
        BigDecimal positionsValue,
        BigDecimal equity,
        BigDecimal peakEquity,
        double drawdownPct,
        double totalReturnPct,
        List<Holding> holdings) {

    public record Holding(
            String symbol,
            BigDecimal quantity,
            BigDecimal avgCost,
            BigDecimal price,
            BigDecimal marketValue,
            double weightPct,
            double pnlPct,
            BigDecimal stopLoss,
            BigDecimal takeProfit,
            String sector,
            long daysHeld,
            String thesis) {
    }

    public double cashPct() {
        return equity.signum() == 0 ? 100.0 : cash.doubleValue() / equity.doubleValue() * 100.0;
    }

    public boolean holds(String symbol) {
        return holdings.stream().anyMatch(h -> h.symbol().equals(symbol));
    }

    public Holding holding(String symbol) {
        return holdings.stream().filter(h -> h.symbol().equals(symbol)).findFirst().orElse(null);
    }
}
