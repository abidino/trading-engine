package com.trading.market.ta;

import com.trading.market.model.Bar;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Pure, deterministic indicator maths over daily bars: EMA, RSI (Wilder), MACD, ATR (Wilder),
 * returns, 52-week range, volume stats, swing-point support/resistance, a coarse trend label and a
 * momentum score used to rank screener ideas before any LLM sees them.
 */
public class TechnicalCalculator {

    private static final int FRACTAL = 3;
    private static final double CLUSTER_PCT = 0.015;

    public Technicals calculate(String symbol, List<Bar> input) {
        if (input == null || input.size() < 2) {
            throw new IllegalArgumentException("Not enough bars for " + symbol);
        }
        List<Bar> bars = input.stream().sorted(Comparator.comparing(Bar::date)).toList();
        int n = bars.size();
        double[] close = new double[n];
        double[] high = new double[n];
        double[] low = new double[n];
        double[] vol = new double[n];
        for (int i = 0; i < n; i++) {
            close[i] = bars.get(i).close();
            high[i] = bars.get(i).high();
            low[i] = bars.get(i).low();
            vol[i] = bars.get(i).volume();
        }
        double last = close[n - 1];

        Double ema20 = emaLatest(close, 20);
        Double ema50 = emaLatest(close, 50);
        Double ema200 = emaLatest(close, 200);
        Double[] macd = macd(close);
        Double atr = atr(high, low, close, 14);

        int window52 = Math.min(n, 252);
        double hi52 = Double.NEGATIVE_INFINITY;
        double lo52 = Double.POSITIVE_INFINITY;
        for (int i = n - window52; i < n; i++) {
            hi52 = Math.max(hi52, high[i]);
            lo52 = Math.min(lo52, low[i]);
        }

        Double avgVol20 = n >= 20 ? average(vol, n - 20, n) : null;
        Double avgDollarVol20 = null;
        if (n >= 20) {
            double sum = 0;
            for (int i = n - 20; i < n; i++) {
                sum += close[i] * vol[i];
            }
            avgDollarVol20 = sum / 20;
        }
        Double volumeRatio = avgVol20 != null && avgVol20 > 0 ? round(vol[n - 1] / avgVol20) : null;

        List<Double> supports = new ArrayList<>();
        List<Double> resistances = new ArrayList<>();
        supportResistance(bars.subList(Math.max(0, n - 180), n), last, supports, resistances);

        String trend = trend(last, ema20, ema50, ema200);
        Double r20 = ret(close, 20);
        Double r60 = ret(close, 60);
        Double r120 = ret(close, 120);
        Double rsi = rsi(close, 14);

        return new Technicals(
                symbol,
                bars.get(n - 1).date(),
                n,
                round(last),
                ema20, ema50, ema200,
                rsi,
                macd[0], macd[1], macd[2],
                atr,
                atr == null ? null : round(atr / last * 100),
                ret(close, 5), r20, r60, r120,
                round(hi52), round(lo52),
                round((last - hi52) / hi52 * 100),
                avgVol20 == null ? null : round(avgVol20),
                avgDollarVol20 == null ? null : round(avgDollarVol20),
                volumeRatio,
                supports.isEmpty() ? null : supports.get(0),
                resistances.isEmpty() ? null : resistances.get(0),
                supports.stream().limit(4).toList(),
                resistances.stream().limit(4).toList(),
                trend,
                momentumScore(last, ema50, ema200, r20, r60, r120, rsi, (last - hi52) / hi52 * 100));
    }

    /**
     * Rough 0..100 rank used only to shortlist screener ideas: rewards medium-term strength, price
     * above rising averages and proximity to 52-week highs, penalises overbought RSI.
     */
    static double momentumScore(double last, Double ema50, Double ema200, Double r20, Double r60,
                                Double r120, Double rsi, double pctFromHigh) {
        double score = 50;
        if (r60 != null) score += clamp(r60, -30, 40) * 0.5;
        if (r120 != null) score += clamp(r120, -40, 60) * 0.25;
        if (r20 != null) score += clamp(r20, -15, 20) * 0.5;
        if (ema50 != null) score += last > ema50 ? 6 : -8;
        if (ema200 != null) score += last > ema200 ? 6 : -10;
        score += clamp(pctFromHigh, -40, 0) * 0.3;
        if (rsi != null && rsi > 78) score -= (rsi - 78);
        return round(clamp(score, 0, 100));
    }

    static String trend(double last, Double ema20, Double ema50, Double ema200) {
        if (ema50 == null) {
            return "UNKNOWN";
        }
        boolean above50 = last > ema50;
        boolean above200 = ema200 == null || last > ema200;
        boolean stacked = ema20 != null && ema20 > ema50 && (ema200 == null || ema50 > ema200);
        if (above50 && above200 && stacked) return "STRONG_UPTREND";
        if (above50 && above200) return "UPTREND";
        if (!above50 && !above200) return ema20 != null && ema20 < ema50 ? "DOWNTREND" : "WEAK";
        return "SIDEWAYS";
    }

    // ---------------------------------------------------------------- indicators

    private Double emaLatest(double[] values, int period) {
        double[] s = emaSeries(values, period);
        return s == null ? null : round(s[s.length - 1]);
    }

    private double[] emaSeries(double[] values, int period) {
        if (values.length < period) {
            return null;
        }
        double[] ema = new double[values.length - period + 1];
        double k = 2.0 / (period + 1);
        double seed = 0;
        for (int i = 0; i < period; i++) {
            seed += values[i];
        }
        ema[0] = seed / period;
        for (int i = period; i < values.length; i++) {
            ema[i - period + 1] = (values[i] - ema[i - period]) * k + ema[i - period];
        }
        return ema;
    }

    private Double rsi(double[] closes, int period) {
        if (closes.length < period + 1) {
            return null;
        }
        double gain = 0;
        double loss = 0;
        for (int i = 1; i <= period; i++) {
            double c = closes[i] - closes[i - 1];
            if (c >= 0) gain += c; else loss -= c;
        }
        double avgGain = gain / period;
        double avgLoss = loss / period;
        for (int i = period + 1; i < closes.length; i++) {
            double c = closes[i] - closes[i - 1];
            avgGain = (avgGain * (period - 1) + Math.max(c, 0)) / period;
            avgLoss = (avgLoss * (period - 1) + Math.max(-c, 0)) / period;
        }
        if (avgLoss == 0) {
            return 100.0;
        }
        return round(100.0 - 100.0 / (1.0 + avgGain / avgLoss));
    }

    private Double[] macd(double[] closes) {
        double[] fast = emaSeries(closes, 12);
        double[] slow = emaSeries(closes, 26);
        if (fast == null || slow == null) {
            return new Double[]{null, null, null};
        }
        int offset = 26 - 12;
        double[] line = new double[slow.length];
        for (int i = 0; i < slow.length; i++) {
            line[i] = fast[i + offset] - slow[i];
        }
        double[] signal = emaSeries(line, 9);
        double m = line[line.length - 1];
        if (signal == null) {
            return new Double[]{round(m), null, null};
        }
        double s = signal[signal.length - 1];
        return new Double[]{round(m), round(s), round(m - s)};
    }

    private Double atr(double[] high, double[] low, double[] close, int period) {
        int n = close.length;
        if (n < period + 1) {
            return null;
        }
        double sum = 0;
        for (int i = 1; i <= period; i++) {
            sum += trueRange(high[i], low[i], close[i - 1]);
        }
        double atr = sum / period;
        for (int i = period + 1; i < n; i++) {
            atr = (atr * (period - 1) + trueRange(high[i], low[i], close[i - 1])) / period;
        }
        return round(atr);
    }

    private static double trueRange(double h, double l, double prevClose) {
        return Math.max(h - l, Math.max(Math.abs(h - prevClose), Math.abs(l - prevClose)));
    }

    private static Double ret(double[] close, int days) {
        int n = close.length;
        if (n <= days || close[n - 1 - days] <= 0) {
            return null;
        }
        return round((close[n - 1] / close[n - 1 - days] - 1) * 100);
    }

    private static double average(double[] v, int from, int to) {
        double s = 0;
        for (int i = from; i < to; i++) {
            s += v[i];
        }
        return s / (to - from);
    }

    // ---------------------------------------------------------------- support / resistance

    private void supportResistance(List<Bar> bars, double last, List<Double> supports, List<Double> resistances) {
        List<Double> levels = new ArrayList<>();
        for (int i = FRACTAL; i < bars.size() - FRACTAL; i++) {
            double h = bars.get(i).high();
            double l = bars.get(i).low();
            boolean isHigh = true;
            boolean isLow = true;
            for (int j = i - FRACTAL; j <= i + FRACTAL; j++) {
                if (j == i) continue;
                if (bars.get(j).high() > h) isHigh = false;
                if (bars.get(j).low() < l) isLow = false;
            }
            if (isHigh) levels.add(h);
            if (isLow) levels.add(l);
        }
        for (double level : cluster(levels)) {
            if (level < last) supports.add(round(level));
            else if (level > last) resistances.add(round(level));
        }
        supports.sort(Comparator.reverseOrder());
        resistances.sort(Comparator.naturalOrder());
    }

    private List<Double> cluster(List<Double> levels) {
        List<Double> sorted = new ArrayList<>(levels);
        sorted.sort(Comparator.naturalOrder());
        List<Double> out = new ArrayList<>();
        int i = 0;
        while (i < sorted.size()) {
            double sum = sorted.get(i);
            int count = 1;
            int j = i + 1;
            while (j < sorted.size() && Math.abs(sorted.get(j) - sorted.get(i)) / sorted.get(i) <= CLUSTER_PCT) {
                sum += sorted.get(j);
                count++;
                j++;
            }
            out.add(sum / count);
            i = j;
        }
        return out;
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    private static double round(double v) {
        return Math.round(v * 10_000.0) / 10_000.0;
    }
}
