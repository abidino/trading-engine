package com.trading.market.mock;

import com.trading.market.FundamentalsProvider;
import com.trading.market.IdeaSource;
import com.trading.market.MacroProvider;
import com.trading.market.model.MacroIndicator;
import com.trading.market.model.SocialBuzz;
import com.trading.market.MarketDataProvider;
import com.trading.market.model.AssetInfo;
import com.trading.market.model.Bar;
import com.trading.market.model.Fundamentals;
import com.trading.market.model.IdeaHit;
import com.trading.market.model.MarketClock;
import com.trading.market.model.NewsItem;
import com.trading.market.model.Quote;
import com.trading.market.model.TradingDay;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Deterministic offline market used by the {@code mock} profile and the tests. Each symbol gets a
 * reproducible random walk (seeded by its name) with its own drift, so some symbols trend up and
 * some down. Tests can pin a price with {@link #overridePrice} and open/close the market with
 * {@link #setMarketOpen}.
 */
public class SyntheticMarket implements MarketDataProvider, FundamentalsProvider, IdeaSource, MacroProvider {

    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final List<String> UNIVERSE = List.of(
            "AAPL", "MSFT", "NVDA", "AMZN", "META", "GOOGL", "AVGO", "AMD", "CRM", "NFLX",
            "COST", "LLY", "JPM", "XOM", "CAT", "UBER", "PLTR", "SHOP", "PANW", "ANET");

    private final Map<String, Double> priceOverrides = new ConcurrentHashMap<>();
    private final Map<String, LocalDate> earningsOverrides = new ConcurrentHashMap<>();
    private volatile boolean marketOpen = true;
    /** When set, every quote reports this trade time instead of "now" (e.g. a stale pre-market print). */
    private volatile Instant quoteTimeOverride;

    public void setMarketOpen(boolean open) {
        this.marketOpen = open;
    }

    public void overridePrice(String symbol, double price) {
        priceOverrides.put(symbol, price);
    }

    /** Pins the next earnings date of a symbol (reported after the close). */
    public void overrideEarnings(String symbol, LocalDate date) {
        earningsOverrides.put(symbol, date);
    }

    public void overrideQuoteTime(Instant asOf) {
        this.quoteTimeOverride = asOf;
    }

    public void clearOverrides() {
        priceOverrides.clear();
        earningsOverrides.clear();
        quoteTimeOverride = null;
    }

    // ---------------------------------------------------------------- MarketDataProvider

    @Override
    public MarketClock clock() {
        Instant now = Instant.now();
        return new MarketClock(marketOpen, now, now.plus(1, ChronoUnit.DAYS), now.plus(6, ChronoUnit.HOURS));
    }

    @Override
    public List<TradingDay> calendar(LocalDate from, LocalDate to) {
        List<TradingDay> days = new ArrayList<>();
        for (LocalDate d = from; !d.isAfter(to); d = d.plusDays(1)) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                days.add(new TradingDay(d, LocalTime.of(9, 30), LocalTime.of(16, 0)));
            }
        }
        return days;
    }

    @Override
    public Map<String, List<Bar>> dailyBars(Collection<String> symbols, int calendarDays) {
        Map<String, List<Bar>> out = new LinkedHashMap<>();
        for (String s : symbols) {
            out.put(s, bars(s, calendarDays));
        }
        return out;
    }

    @Override
    public Map<String, Quote> quotes(Collection<String> symbols) {
        Map<String, Quote> out = new LinkedHashMap<>();
        for (String s : symbols) {
            List<Bar> bars = bars(s, 10);
            Bar last = bars.get(bars.size() - 1);
            Bar prev = bars.get(bars.size() - 2);
            double price = priceOverrides.getOrDefault(s, last.close());
            out.put(s, new Quote(s, price, prev.close(), (price - prev.close()) / prev.close() * 100,
                    Math.max(price, last.high()), Math.min(price, last.low()), last.volume(),
                    quoteTimeOverride == null ? Instant.now() : quoteTimeOverride));
        }
        return out;
    }

    @Override
    public List<NewsItem> news(String symbol, int limit) {
        Instant now = Instant.now();
        if (symbol == null) {
            return marketNews(limit);
        }
        return List.of(
                new NewsItem(now.minus(3, ChronoUnit.HOURS), symbol + " beats quarterly revenue estimates",
                        "Revenue grew double digits year over year; guidance was reaffirmed.", "synthetic", List.of(symbol)),
                new NewsItem(now.minus(1, ChronoUnit.DAYS), "Analyst raises " + symbol + " price target",
                        "A brokerage lifted its target citing margin expansion.", "synthetic", List.of(symbol)));
    }

    @Override
    public List<String> mostActives(int top) {
        return UNIVERSE.subList(0, Math.min(top, UNIVERSE.size()));
    }

    @Override
    public List<String> topGainers(int top) {
        return UNIVERSE.subList(Math.max(0, UNIVERSE.size() - top), UNIVERSE.size());
    }

    @Override
    public Optional<AssetInfo> asset(String symbol) {
        return Optional.of(new AssetInfo(symbol, symbol + " Inc.", "NASDAQ", true, true));
    }

    // ---------------------------------------------------------------- FundamentalsProvider

    @Override
    public Fundamentals fundamentals(String symbol) {
        Random r = new Random(symbol.hashCode());
        return new Fundamentals(symbol, symbol + " Inc.", r.nextBoolean() ? "Technology" : "Industrials",
                20_000 + r.nextDouble() * 500_000, 15 + r.nextDouble() * 30, 2 + r.nextDouble() * 8,
                r.nextDouble() * 40 - 5, r.nextDouble() * 30, 40 + r.nextDouble() * 30, 5 + r.nextDouble() * 20,
                10 + r.nextDouble() * 25, r.nextDouble() * 1.5, 0.8 + r.nextDouble(), null, null,
                10, 15, 8, 1, 0, earningsOverrides.getOrDefault(symbol, LocalDate.now(NEW_YORK).plusDays(20 + r.nextInt(40))),
                earningsOverrides.containsKey(symbol) ? "amc" : null);
    }

    // ---------------------------------------------------------------- MacroProvider

    @Override
    public List<NewsItem> marketNews(int limit) {
        Instant now = Instant.now();
        return List.of(
                new NewsItem(now.minus(2, ChronoUnit.HOURS), "Fed holds rates steady, signals patience",
                        "Policy makers left rates unchanged and see inflation easing.", "synthetic", List.of()),
                new NewsItem(now.minus(5, ChronoUnit.HOURS), "Oil slips as supply concerns ease",
                        "Crude fell for a second day.", "synthetic", List.of()));
    }

    @Override
    public List<MacroIndicator> indicators() {
        LocalDate d = LocalDate.now(NEW_YORK).minusDays(1);
        return List.of(
                new MacroIndicator("VIXCLS", "VIX volatility index", d, 15.2, 15.8, 17.1),
                new MacroIndicator("DGS10", "10-year Treasury yield %", d, 4.4, 4.38, 4.3));
    }

    @Override
    public Map<String, SocialBuzz> socialBuzz() {
        return Map.of("NVDA", new SocialBuzz("NVDA", 1, 120, 90, 300, 2),
                "PLTR", new SocialBuzz("PLTR", 2, 80, 20, 200, 9));
    }

    // ---------------------------------------------------------------- IdeaSource

    @Override
    public String name() {
        return "synthetic";
    }

    @Override
    public List<IdeaHit> ideas() {
        List<IdeaHit> out = new ArrayList<>();
        for (String s : UNIVERSE) {
            out.add(new IdeaHit(s, "synthetic", Map.of()));
        }
        return out;
    }

    // ---------------------------------------------------------------- helpers

    private List<Bar> bars(String symbol, int calendarDays) {
        LocalDate today = LocalDate.now(NEW_YORK);
        LocalDate start = today.minusDays(calendarDays);
        // Walk from a fixed anchor so the series is stable no matter which window is requested.
        LocalDate anchor = today.minusDays(800);
        Random r = new Random(symbol.hashCode() * 31L);
        double drift = (r.nextDouble() - 0.4) * 0.004; // mostly positive drift
        double price = 50 + r.nextDouble() * 300;
        List<Bar> out = new ArrayList<>();
        for (LocalDate d = anchor; !d.isAfter(today); d = d.plusDays(1)) {
            if (d.getDayOfWeek() == DayOfWeek.SATURDAY || d.getDayOfWeek() == DayOfWeek.SUNDAY) {
                continue;
            }
            double ret = drift + r.nextGaussian() * 0.015;
            double open = price;
            double close = Math.max(1, price * (1 + ret));
            double high = Math.max(open, close) * (1 + Math.abs(r.nextGaussian()) * 0.006);
            double low = Math.min(open, close) * (1 - Math.abs(r.nextGaussian()) * 0.006);
            long volume = (long) (2_000_000 + r.nextDouble() * 8_000_000);
            price = close;
            if (!d.isBefore(start)) {
                out.add(new Bar(d, round(open), round(high), round(low), round(close), volume));
            }
        }
        return out;
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
