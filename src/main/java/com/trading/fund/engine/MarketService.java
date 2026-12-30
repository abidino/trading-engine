package com.trading.fund.engine;

import com.trading.market.FundamentalsProvider;
import com.trading.market.MarketDataProvider;
import com.trading.market.model.Bar;
import com.trading.market.model.Fundamentals;
import com.trading.market.model.MarketClock;
import com.trading.market.model.NewsItem;
import com.trading.market.model.Quote;
import com.trading.market.model.TradingDay;
import com.trading.market.ta.TechnicalCalculator;
import com.trading.market.ta.Technicals;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Facade over the market data providers with a short-lived bar cache, so a decision cycle that
 * looks at the same symbol from several agents fetches its history once.
 */
@Slf4j
@Service
public class MarketService {

    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final int BAR_HISTORY_DAYS = 420;
    private static final Duration BAR_TTL = Duration.ofMinutes(60);

    private final MarketDataProvider market;
    private final FundamentalsProvider fundamentalsProvider;
    private final TechnicalCalculator calculator = new TechnicalCalculator();
    private final Map<String, CachedBars> barCache = new ConcurrentHashMap<>();
    private volatile LocalDate calendarFrom;
    private volatile List<TradingDay> calendarDays = List.of();

    private record CachedBars(Instant at, List<Bar> bars) {
    }

    public MarketService(MarketDataProvider market, FundamentalsProvider fundamentalsProvider) {
        this.market = market;
        this.fundamentalsProvider = fundamentalsProvider;
    }

    public MarketClock clock() {
        return market.clock();
    }

    public List<TradingDay> calendar(LocalDate from, LocalDate to) {
        return market.calendar(from, to);
    }

    /** Today's regular session in New York, or null when the market does not open today. */
    public TradingDay today() {
        LocalDate date = LocalDate.now(NEW_YORK);
        return tradingDays(date).stream().filter(d -> d.date().equals(date)).findFirst().orElse(null);
    }

    /** The first trading day after {@code date}, or null if the calendar has none within two weeks. */
    public TradingDay nextTradingDay(LocalDate date) {
        return tradingDays(date).stream().filter(d -> d.date().isAfter(date)).findFirst().orElse(null);
    }

    /**
     * False when the quote's last trade printed before today's regular open — a pre-market or
     * previous-day price. Fills use regular-session prices only, so a gap at the open is booked at
     * the price the market really opened at, not at a stale or thin extended-hours print.
     */
    public boolean regularSessionQuote(Quote q) {
        return q != null && regularSessionPrint(q.asOf(), today(), Instant.now());
    }

    /** Pure form of {@link #regularSessionQuote}. Package-private for tests. */
    static boolean regularSessionPrint(Instant asOf, TradingDay today, Instant now) {
        if (asOf == null || today == null) {
            return true;
        }
        Instant open = today.date().atTime(today.open()).atZone(NEW_YORK).toInstant();
        if (now.isBefore(open)) {
            // The broker clock says open but the calendar has not opened yet (synthetic market): nothing to compare.
            return true;
        }
        return !asOf.isBefore(open);
    }

    private List<TradingDay> tradingDays(LocalDate from) {
        if (!from.equals(calendarFrom)) {
            calendarDays = market.calendar(from, from.plusDays(14));
            calendarFrom = from;
        }
        return calendarDays;
    }

    public Map<String, Quote> quotes(Collection<String> symbols) {
        if (symbols.isEmpty()) {
            return Map.of();
        }
        return market.quotes(symbols);
    }

    public Fundamentals fundamentals(String symbol) {
        return fundamentalsProvider.fundamentals(symbol);
    }

    public List<NewsItem> news(String symbol, int limit) {
        try {
            return market.news(symbol, limit);
        } catch (Exception e) {
            log.warn("news failed for {}: {}", symbol, e.getMessage());
            return List.of();
        }
    }

    public Map<String, List<Bar>> bars(Collection<String> symbols) {
        Map<String, List<Bar>> out = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        Instant now = Instant.now();
        for (String s : symbols) {
            CachedBars c = barCache.get(s);
            if (c != null && Duration.between(c.at(), now).compareTo(BAR_TTL) < 0) {
                out.put(s, c.bars());
            } else {
                missing.add(s);
            }
        }
        if (!missing.isEmpty()) {
            Map<String, List<Bar>> fetched = market.dailyBars(missing, BAR_HISTORY_DAYS);
            fetched.forEach((s, bars) -> {
                barCache.put(s, new CachedBars(now, bars));
                out.put(s, bars);
            });
        }
        return out;
    }

    /** Indicators for every symbol that has at least 30 bars; others are left out. */
    public Map<String, Technicals> technicals(Collection<String> symbols) {
        Map<String, Technicals> out = new LinkedHashMap<>();
        bars(symbols).forEach((s, bars) -> {
            if (bars != null && bars.size() >= 30) {
                try {
                    out.put(s, calculator.calculate(s, bars));
                } catch (Exception e) {
                    log.debug("technicals failed for {}: {}", s, e.getMessage());
                }
            }
        });
        return out;
    }

    public List<Bar> recentBars(String symbol, int count) {
        List<Bar> bars = bars(List.of(symbol)).getOrDefault(symbol, List.of());
        return bars.subList(Math.max(0, bars.size() - count), bars.size());
    }
}
