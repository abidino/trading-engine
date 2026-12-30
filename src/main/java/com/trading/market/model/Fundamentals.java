package com.trading.market.model;

import java.time.LocalDate;

/**
 * Company profile + key metrics. Every numeric field is nullable: providers often omit values.
 * Margins / growth / ROE are percentages (e.g. 25.3 means 25.3%).
 */
public record Fundamentals(
        String symbol,
        String name,
        String industry,
        Double marketCapMillions,
        Double peTtm,
        Double psTtm,
        Double epsGrowthYoy,
        Double revenueGrowthYoy,
        Double grossMargin,
        Double netMargin,
        Double roe,
        Double debtToEquity,
        Double beta,
        Double week52High,
        Double week52Low,
        Integer analystStrongBuy,
        Integer analystBuy,
        Integer analystHold,
        Integer analystSell,
        Integer analystStrongSell,
        LocalDate nextEarningsDate,
        /** When the next report comes out: "bmo" (before the open), "amc" (after the close), "dmh" or null. */
        String nextEarningsHour) {

    public static Fundamentals empty(String symbol) {
        return new Fundamentals(symbol, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, null, null, null, null);
    }
}
