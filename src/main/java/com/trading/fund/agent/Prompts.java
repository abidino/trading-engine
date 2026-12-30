package com.trading.fund.agent;

import com.trading.fund.domain.Lesson;
import com.trading.fund.engine.FundSnapshot;
import com.trading.market.model.Fundamentals;
import com.trading.market.model.NewsItem;
import com.trading.market.model.Quote;
import com.trading.market.ta.Technicals;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** Shared prompt fragments and number formatting for all agents. */
public final class Prompts {

    private Prompts() {
    }

    public static final String MANDATE = """
            You work inside an autonomous AI investment fund that trades US-listed stocks with a paper account.
            Mandate: long-only common stocks and ETFs, no options, no shorting, no leverage, fractional shares allowed.
            Objective: beat a buy-and-hold of SPY over months, with smaller drawdowns. Style: swing trading — holding
            periods of days to a few weeks, sometimes longer for strong trends. Full decision cycles run three times
            per trading day (about 09:45, 12:30 and 15:15 New York time), plus a pre-open check of the holdings at
            08:45; stop-losses and take-profits are enforced automatically by code between cycles. The fund trades only
            in the regular session (09:30-16:00): every fill uses a regular-session price, so an overnight gap fills at
            the price the market opens at, past any stop. Hard risk limits are also enforced by code after you answer.
            Every answer you give is stored and reviewed weekly against what the market actually did, so be specific,
            state your uncertainty honestly, and prefer doing nothing over a low-quality trade.
            Always answer with ONE JSON object exactly matching the schema you are given. No markdown, no prose outside JSON.
            """;

    private static final java.time.ZoneId NEW_YORK = java.time.ZoneId.of("America/New_York");

    /** First line of every agent input: models do not know today's date unless told. */
    public static String now() {
        java.time.ZonedDateTime t = java.time.ZonedDateTime.now(NEW_YORK);
        return String.format(Locale.ROOT, "Today is %s (%s), %02d:%02d New York time. Dates in this input are real, not typos.",
                t.toLocalDate(), t.getDayOfWeek(), t.getHour(), t.getMinute());
    }

    /** One-line retail-attention summary for a ticker. */
    public static String social(com.trading.market.model.SocialBuzz b) {
        if (b == null) {
            return "not among the most-discussed tickers on Reddit";
        }
        return String.format(Locale.ROOT, "Reddit rank #%d, %d mentions in 24h (%+.0f%% vs the previous 24h)",
                b.rank(), b.mentions(), b.mentionChangePct());
    }

    public static String lessons(List<Lesson> lessons) {
        if (lessons == null || lessons.isEmpty()) {
            return "No lessons recorded yet.";
        }
        StringBuilder sb = new StringBuilder();
        for (Lesson l : lessons) {
            sb.append("- ");
            if (l.getCategory() != null) {
                sb.append('[').append(l.getCategory()).append("] ");
            }
            sb.append(l.getBody()).append('\n');
        }
        return sb.toString().trim();
    }

    public static String fund(FundSnapshot f) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT,
                "Equity %s USD | cash %s USD (%.1f%%) | invested %s USD | total return %+.2f%% since inception | drawdown from peak %.2f%%%n",
                f.equity(), f.cash(), f.cashPct(), f.positionsValue(), f.totalReturnPct(), f.drawdownPct()));
        if (f.holdings().isEmpty()) {
            sb.append("No open positions.");
        } else {
            sb.append("Open positions:\n");
            for (FundSnapshot.Holding h : f.holdings()) {
                sb.append(String.format(Locale.ROOT,
                        "- %s: qty %s, avg cost %s, last %s, value %s (%.1f%% of equity), P/L %+.2f%%, stop %s, target %s, held %d days. Thesis: %s%n",
                        h.symbol(), h.quantity().stripTrailingZeros().toPlainString(), n2(h.avgCost()), n2(h.price()),
                        n2(h.marketValue()), h.weightPct(), h.pnlPct(), n2(h.stopLoss()), n2(h.takeProfit()),
                        h.daysHeld(), h.thesis() == null ? "-" : truncate(h.thesis(), 240)));
            }
        }
        return sb.toString().trim();
    }

    public static String technicals(Technicals t) {
        if (t == null) {
            return "No price history available.";
        }
        return String.format(Locale.ROOT, """
                        As of %s (%d daily bars). Close %s. Trend label (code): %s. Momentum score (code, 0-100): %.0f
                        EMA20 %s | EMA50 %s | EMA200 %s
                        RSI14 %s | MACD %s signal %s histogram %s
                        ATR14 %s (%s%% of price)
                        Returns: 5d %s%% | 20d %s%% | 60d %s%% | 120d %s%%
                        52w high %s | 52w low %s | distance from 52w high %s%%
                        Avg volume 20d %s shares | avg dollar volume 20d %s | last-day volume ratio %s
                        Nearest support %s | nearest resistance %s | supports %s | resistances %s""",
                t.asOf(), t.bars(), n2(t.close()), t.trend(), t.momentumScore(),
                n2(t.ema20()), n2(t.ema50()), n2(t.ema200()),
                n1(t.rsi14()), n3(t.macd()), n3(t.macdSignal()), n3(t.macdHistogram()),
                n2(t.atr14()), n2(t.atrPct()),
                n1(t.return5d()), n1(t.return20d()), n1(t.return60d()), n1(t.return120d()),
                n2(t.high52w()), n2(t.low52w()), n1(t.pctFrom52wHigh()),
                big(t.avgVolume20()), big(t.avgDollarVolume20()), n2(t.volumeRatio()),
                n2(t.nearestSupport()), n2(t.nearestResistance()), t.supports(), t.resistances());
    }

    public static String quote(Quote q) {
        if (q == null) {
            return "No live quote.";
        }
        long ageMin = Duration.between(q.asOf(), Instant.now()).toMinutes();
        return String.format(Locale.ROOT, "Last %s (%+.2f%% vs previous close %s), day range %s - %s, quote age %d min",
                n2(q.price()), q.changePct(), n2(q.previousClose()), n2(q.dayLow()), n2(q.dayHigh()), ageMin);
    }

    public static String fundamentals(Fundamentals f) {
        if (f == null) {
            return "No fundamentals.";
        }
        return String.format(Locale.ROOT, """
                        Name %s | industry %s | market cap %s M USD | beta %s
                        P/E ttm %s | P/S ttm %s | EPS growth yoy %s%% | revenue growth yoy %s%%
                        Gross margin %s%% | net margin %s%% | ROE %s%% | debt/equity %s
                        Analysts (latest month): strong buy %s, buy %s, hold %s, sell %s, strong sell %s
                        Next earnings date: %s""",
                orDash(f.name()), orDash(f.industry()), n0(f.marketCapMillions()), n2(f.beta()),
                n1(f.peTtm()), n1(f.psTtm()), n1(f.epsGrowthYoy()), n1(f.revenueGrowthYoy()),
                n1(f.grossMargin()), n1(f.netMargin()), n1(f.roe()), n2(f.debtToEquity()),
                orDash(f.analystStrongBuy()), orDash(f.analystBuy()), orDash(f.analystHold()),
                orDash(f.analystSell()), orDash(f.analystStrongSell()),
                f.nextEarningsDate() == null ? "unknown / none in the next 90 days"
                        : com.trading.fund.engine.EarningsWatch.describe(f.nextEarningsDate(), f.nextEarningsHour()));
    }

    public static String news(List<NewsItem> items) {
        if (items == null || items.isEmpty()) {
            return "No recent news.";
        }
        StringBuilder sb = new StringBuilder();
        for (NewsItem n : items) {
            sb.append("- ").append(n.publishedAt()).append(" [").append(n.source()).append("] ")
                    .append(n.headline());
            if (n.summary() != null && !n.summary().isBlank()) {
                sb.append(" — ").append(truncate(n.summary(), 300));
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    public static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "…";
    }

    public static String n0(Number v) {
        return v == null ? "-" : String.format(Locale.ROOT, "%.0f", v.doubleValue());
    }

    public static String n1(Number v) {
        return v == null ? "-" : String.format(Locale.ROOT, "%.1f", v.doubleValue());
    }

    public static String n2(Number v) {
        return v == null ? "-" : String.format(Locale.ROOT, "%.2f", v.doubleValue());
    }

    public static String n3(Number v) {
        return v == null ? "-" : String.format(Locale.ROOT, "%.3f", v.doubleValue());
    }

    public static String big(Number v) {
        if (v == null) {
            return "-";
        }
        double d = v.doubleValue();
        if (d >= 1e9) return String.format(Locale.ROOT, "%.2fB", d / 1e9);
        if (d >= 1e6) return String.format(Locale.ROOT, "%.1fM", d / 1e6);
        if (d >= 1e3) return String.format(Locale.ROOT, "%.0fK", d / 1e3);
        return String.format(Locale.ROOT, "%.0f", d);
    }

    private static String orDash(Object o) {
        return o == null ? "-" : o.toString();
    }
}
