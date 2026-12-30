package com.trading.market.macro;

import com.trading.market.MacroProvider;
import com.trading.market.MarketDataProvider;
import com.trading.market.MarketProperties;
import com.trading.market.model.MacroIndicator;
import com.trading.market.model.NewsItem;
import com.trading.market.model.SocialBuzz;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Free market-wide context, each source optional (a failing source is logged and skipped):
 * <ul>
 *   <li>Finnhub general news (Reuters, CNBC, ...) + Alpaca market news — macro and market headlines;</li>
 *   <li>FRED CSV (no key) — VIX, 10-year and 2-year Treasury yields, 10y-2y spread, oil, high-yield spread;</li>
 *   <li>ApeWisdom (no key) — Reddit mention counts per ticker and their 24h change.</li>
 * </ul>
 * Results are cached briefly so several agents in one cycle share one fetch.
 */
@Slf4j
public class RealMacroProvider implements MacroProvider {

    private static final Map<String, String> FRED_SERIES = new LinkedHashMap<>();

    static {
        FRED_SERIES.put("VIXCLS", "VIX volatility index");
        FRED_SERIES.put("DGS10", "10-year Treasury yield %");
        FRED_SERIES.put("DGS2", "2-year Treasury yield %");
        FRED_SERIES.put("T10Y2Y", "10y-2y yield spread %");
        FRED_SERIES.put("BAMLH0A0HYM2", "High-yield credit spread %");
        FRED_SERIES.put("DCOILWTICO", "WTI crude oil USD");
    }

    private final MarketProperties properties;
    private final MarketDataProvider market;
    private final ObjectMapper objectMapper;
    private final RestClient client;
    /** FRED's CDN resets HTTP/2 and browser-like clients; a plain HTTP/1.1 client is accepted. */
    private final RestClient fredClient;
    private final Map<String, Cached<?>> cache = new LinkedHashMap<>();

    private record Cached<T>(Instant at, T value) {
    }

    public RealMacroProvider(MarketProperties properties, MarketDataProvider market, ObjectMapper objectMapper) {
        this.properties = properties;
        this.market = market;
        this.objectMapper = objectMapper;
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15))
                .followRedirects(HttpClient.Redirect.NORMAL).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(30));
        HttpClient http11 = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build();
        JdkClientHttpRequestFactory fredFactory = new JdkClientHttpRequestFactory(http11);
        fredFactory.setReadTimeout(Duration.ofSeconds(30));
        this.fredClient = RestClient.builder().requestFactory(fredFactory)
                .defaultHeader("User-Agent", "curl/8.7.1")
                .defaultHeader("Accept", "*/*")
                .build();
        this.client = RestClient.builder().requestFactory(factory)
                .defaultHeader("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .build();
    }

    @Override
    public List<NewsItem> marketNews(int limit) {
        List<NewsItem> all = cached("news", Duration.ofMinutes(10), () -> {
            List<NewsItem> items = new ArrayList<>();
            try {
                String key = properties.getFinnhub().getApiKey();
                String body = client.get().uri(properties.getFinnhub().getBaseUrl() + "/news?category=general&token=" + key)
                        .retrieve().body(String.class);
                for (JsonNode n : objectMapper.readTree(body)) {
                    items.add(new NewsItem(Instant.ofEpochSecond(n.path("datetime").asLong()),
                            n.path("headline").asString(""), n.path("summary").asString(""),
                            n.path("source").asString("finnhub"), List.of()));
                }
            } catch (Exception e) {
                log.warn("Finnhub general news failed: {}", e.getMessage());
            }
            try {
                items.addAll(market.news(null, 30));
            } catch (Exception e) {
                log.warn("Alpaca market news failed: {}", e.getMessage());
            }
            Set<String> seen = new LinkedHashSet<>();
            return items.stream()
                    .filter(n -> !n.headline().isBlank() && seen.add(n.headline().toLowerCase()))
                    .sorted(Comparator.comparing(NewsItem::publishedAt).reversed())
                    .toList();
        });
        return all.subList(0, Math.min(limit, all.size()));
    }

    @Override
    public List<MacroIndicator> indicators() {
        return cached("fred", Duration.ofHours(1), () -> {
            List<MacroIndicator> out = new ArrayList<>();
            String apiKey = properties.getMacro().getFredApiKey();
            for (Map.Entry<String, String> s : FRED_SERIES.entrySet()) {
                try {
                    MacroIndicator m;
                    if (apiKey != null && !apiKey.isBlank()) {
                        String json = fredClient.get().uri(properties.getMacro().getFredApiUrl() + "?series_id=" + s.getKey()
                                        + "&api_key=" + apiKey + "&file_type=json&sort_order=desc&limit=15")
                                .retrieve().body(String.class);
                        m = parseFredApi(s.getKey(), s.getValue(), objectMapper.readTree(json));
                    } else {
                        String csv = fredClient.get().uri(properties.getMacro().getFredUrl() + "?id=" + s.getKey())
                                .retrieve().body(String.class);
                        m = parseFred(s.getKey(), s.getValue(), csv);
                    }
                    if (m != null) {
                        out.add(m);
                    }
                } catch (Exception e) {
                    log.warn("FRED {} failed: {}", s.getKey(), maskApiKey(e.getMessage()));
                }
            }
            return out;
        });
    }

    @Override
    public Map<String, SocialBuzz> socialBuzz() {
        return cached("social", Duration.ofMinutes(30), () -> {
            Map<String, SocialBuzz> out = new LinkedHashMap<>();
            for (int page = 1; page <= properties.getMacro().getSocialPages(); page++) {
                try {
                    String body = client.get().uri(properties.getMacro().getApeWisdomUrl() + page)
                            .retrieve().body(String.class);
                    for (JsonNode r : objectMapper.readTree(body).path("results")) {
                        String symbol = r.path("ticker").asString("").toUpperCase();
                        if (!symbol.isBlank()) {
                            JsonNode prevRank = r.path("rank_24h_ago");
                            out.putIfAbsent(symbol, new SocialBuzz(symbol, r.path("rank").asInt(),
                                    r.path("mentions").asInt(), r.path("mentions_24h_ago").asInt(),
                                    r.path("upvotes").asInt(), prevRank.isNumber() ? prevRank.asInt() : null));
                        }
                    }
                } catch (Exception e) {
                    log.warn("ApeWisdom page {} failed: {}", page, e.getMessage());
                    break;
                }
            }
            return out;
        });
    }

    /** Error messages can carry the request URL; never let the API key reach the logs. Package-private for tests. */
    static String maskApiKey(String message) {
        return message == null ? null : message.replaceAll("api_key=[^&\"\\s]+", "api_key=***");
    }

    /** Parses the official FRED API answer (observations newest first). Package-private for tests. */
    static MacroIndicator parseFredApi(String id, String name, JsonNode root) {
        StringBuilder csv = new StringBuilder("observation_date,").append(id).append('\n');
        List<String> rows = new ArrayList<>();
        for (JsonNode o : root.path("observations")) {
            rows.add(o.path("date").asString("") + "," + o.path("value").asString(""));
        }
        java.util.Collections.reverse(rows);
        rows.forEach(r -> csv.append(r).append('\n'));
        return parseFred(id, name, csv.toString());
    }

    /** Parses a FRED graph CSV ("date,value" rows; holidays have empty or "." values). Package-private for tests. */
    static MacroIndicator parseFred(String id, String name, String csv) {
        if (csv == null) {
            return null;
        }
        List<LocalDate> dates = new ArrayList<>();
        List<Double> values = new ArrayList<>();
        for (String line : csv.split("\\R")) {
            String[] parts = line.split(",");
            if (parts.length < 2 || !parts[0].matches("\\d{4}-\\d{2}-\\d{2}")) {
                continue;
            }
            try {
                values.add(Double.parseDouble(parts[1].trim()));
                dates.add(LocalDate.parse(parts[0]));
            } catch (NumberFormatException ignored) {
                // holiday / missing observation
            }
        }
        int n = values.size();
        if (n == 0) {
            return null;
        }
        return new MacroIndicator(id, name, dates.get(n - 1), values.get(n - 1),
                n >= 2 ? values.get(n - 2) : null, n >= 6 ? values.get(n - 6) : null);
    }

    @SuppressWarnings("unchecked")
    private synchronized <T> T cached(String key, Duration ttl, Supplier<T> loader) {
        Cached<?> c = cache.get(key);
        if (c != null && Duration.between(c.at(), Instant.now()).compareTo(ttl) < 0) {
            return (T) c.value();
        }
        T value = loader.get();
        cache.put(key, new Cached<>(Instant.now(), value));
        return value;
    }
}
