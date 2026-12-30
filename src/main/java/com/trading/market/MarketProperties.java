package com.trading.market;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.ArrayList;
import java.util.List;

/** Binds {@code market.*}: data provider selection and API credentials. */
@Data
@ConfigurationProperties(prefix = "market")
public class MarketProperties {

    /** real = Alpaca + Finnhub + TradingView + FRED + ApeWisdom, mock = synthetic offline data. */
    private String provider = "mock";

    private Alpaca alpaca = new Alpaca();
    private Finnhub finnhub = new Finnhub();
    private TradingView tradingview = new TradingView();
    private Macro macro = new Macro();

    @Data
    public static class Alpaca {
        private String keyId;
        private String secretKey;
        private String tradingUrl = "https://paper-api.alpaca.markets";
        private String dataUrl = "https://data.alpaca.markets";
        /** Feed for live quotes; the free plan only allows iex in real time. */
        private String liveFeed = "iex";
        /** Feed for historical daily bars; sip is free when the window ends 15+ minutes ago. */
        private String historicalFeed = "sip";
    }

    @Data
    public static class Finnhub {
        private String apiKey;
        private String baseUrl = "https://finnhub.io/api/v1";
        /** Spacing between calls; the free tier allows 60 calls/minute. */
        private long minIntervalMs = 1100;
    }

    @Data
    public static class TradingView {
        private boolean enabled = true;
        private String scanUrl = "https://scanner.tradingview.com/america/scan";
        private List<Screen> screens = new ArrayList<>();
    }

    @Data
    public static class Screen {
        private String name;
        /** TradingView column to sort by, descending (e.g. Perf.3M, relative_volume_10d_calc). */
        private String sortBy = "Perf.3M";
        private int limit = 30;
        private List<Filter> filters = new ArrayList<>();
    }

    /**
     * One scanner filter. {@code right} is a number, another column name (e.g. SMA50), or "a,b" for
     * {@code in_range}.
     */
    @Data
    public static class Filter {
        private String left;
        private String operation;
        private String right;
    }

    @Data
    public static class Macro {
        /** Free FRED API key (fred.stlouisfed.org). Without it the public CSV download is used. */
        private String fredApiKey;
        private String fredApiUrl = "https://api.stlouisfed.org/fred/series/observations";
        private String fredUrl = "https://fred.stlouisfed.org/graph/fredgraph.csv";
        private String apeWisdomUrl = "https://apewisdom.io/api/v1.0/filter/all-stocks/page/";
        /** Pages of 100 tickers to read from ApeWisdom. */
        private int socialPages = 2;
    }
}
