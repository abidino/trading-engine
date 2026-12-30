package com.trading.market.ta;

import java.time.LocalDate;
import java.util.List;

/**
 * Indicator snapshot computed from daily bars. Values are null when there is not enough history.
 * Returns are percentages (5.2 = +5.2%).
 */
public record Technicals(
        String symbol,
        LocalDate asOf,
        int bars,
        double close,
        Double ema20,
        Double ema50,
        Double ema200,
        Double rsi14,
        Double macd,
        Double macdSignal,
        Double macdHistogram,
        Double atr14,
        Double atrPct,
        Double return5d,
        Double return20d,
        Double return60d,
        Double return120d,
        Double high52w,
        Double low52w,
        Double pctFrom52wHigh,
        Double avgVolume20,
        Double avgDollarVolume20,
        Double volumeRatio,
        Double nearestSupport,
        Double nearestResistance,
        List<Double> supports,
        List<Double> resistances,
        String trend,
        double momentumScore) {
}
