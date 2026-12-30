package com.trading.market.ta;

import com.trading.market.model.Bar;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class TechnicalCalculatorTest {

    private static List<Bar> trend(int n, double start, double step) {
        List<Bar> bars = new ArrayList<>();
        double p = start;
        for (int i = 0; i < n; i++) {
            double wiggle = (i % 5 == 0) ? -step * 2 : step;
            double close = p + wiggle;
            bars.add(new Bar(LocalDate.of(2026, 1, 1).plusDays(i), p, Math.max(p, close) + 1, Math.min(p, close) - 1, close, 1_000_000));
            p = close;
        }
        return bars;
    }

    @Test
    void should_label_steady_rise_as_uptrend_with_positive_momentum() {
        Technicals t = new TechnicalCalculator().calculate("UP", trend(260, 50, 0.5));
        assertThat(t.trend()).isIn("UPTREND", "STRONG_UPTREND");
        assertThat(t.ema20()).isGreaterThan(t.ema50());
        assertThat(t.return60d()).isPositive();
        assertThat(t.atr14()).isPositive();
        assertThat(t.rsi14()).isBetween(50.0, 100.0);
        assertThat(t.momentumScore()).isGreaterThan(60);
        assertThat(t.avgDollarVolume20()).isPositive();
    }

    @Test
    void should_label_steady_fall_as_downtrend() {
        Technicals t = new TechnicalCalculator().calculate("DOWN", trend(260, 300, -0.5));
        assertThat(t.trend()).isIn("DOWNTREND", "WEAK");
        assertThat(t.return60d()).isNegative();
        assertThat(t.momentumScore()).isLessThan(40);
    }

    @Test
    void should_leave_long_averages_null_with_short_history() {
        Technicals t = new TechnicalCalculator().calculate("NEW", trend(40, 20, 0.1));
        assertThat(t.ema200()).isNull();
        assertThat(t.ema20()).isNotNull();
    }
}
