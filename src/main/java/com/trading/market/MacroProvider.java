package com.trading.market;

import com.trading.market.model.MacroIndicator;
import com.trading.market.model.NewsItem;
import com.trading.market.model.SocialBuzz;

import java.util.List;
import java.util.Map;

/** Market-wide context: macro/market news, macro indicators and retail social attention. */
public interface MacroProvider {

    /** Market-wide and macro headlines, newest first. */
    List<NewsItem> marketNews(int limit);

    /** VIX, Treasury yields and similar series. */
    List<MacroIndicator> indicators();

    /** Most-discussed tickers on Reddit, keyed by symbol. */
    Map<String, SocialBuzz> socialBuzz();
}
