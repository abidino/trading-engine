package com.trading.market;

import com.trading.market.model.AssetInfo;
import com.trading.market.model.Bar;
import com.trading.market.model.MarketClock;
import com.trading.market.model.NewsItem;
import com.trading.market.model.Quote;
import com.trading.market.model.TradingDay;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Prices, news and the market calendar (Alpaca in real mode, synthetic in mock mode). */
public interface MarketDataProvider {

    MarketClock clock();

    List<TradingDay> calendar(LocalDate from, LocalDate to);

    /** Daily bars, oldest first, covering roughly the last {@code calendarDays} days. */
    Map<String, List<Bar>> dailyBars(Collection<String> symbols, int calendarDays);

    Map<String, Quote> quotes(Collection<String> symbols);

    /** News for one symbol, or market-wide news when {@code symbol} is null. */
    List<NewsItem> news(String symbol, int limit);

    /** Most active symbols by volume today. */
    List<String> mostActives(int top);

    /** Biggest percentage gainers today. */
    List<String> topGainers(int top);

    Optional<AssetInfo> asset(String symbol);
}
