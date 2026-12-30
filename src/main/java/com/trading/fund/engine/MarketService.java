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

    private static final int BAR_HISTORY_DAYS = 420;
    private static final Duration BAR_TTL = Duration.ofMinutes(60);

    private final MarketDataProvider market;
    private final FundamentalsProvider fundamentalsProvider;
    private final TechnicalCalculator calculator = new TechnicalCalculator();
    private final Map<String, CachedBars> barCache = new ConcurrentHashMap<>();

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
