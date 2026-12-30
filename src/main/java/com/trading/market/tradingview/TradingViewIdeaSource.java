package com.trading.market.tradingview;

import com.trading.market.IdeaSource;
import com.trading.market.MarketProperties;
import com.trading.market.model.IdeaHit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Stock ideas from the free TradingView scanner (JSON over HTTP, no key). Unlike scraped HTML, the
 * scanner filters and sorts server-side and returns structured rows, so a markup change on the
 * website does not break it. Each configured screen is one request; a failing screen is skipped.
 */
@Slf4j
public class TradingViewIdeaSource implements IdeaSource {

    static final List<String> COLUMNS = List.of("name", "close", "change", "market_cap_basic", "sector", "industry",
            "Perf.1M", "Perf.3M", "RSI", "relative_volume_10d_calc", "average_volume_30d_calc",
            "earnings_release_next_date");

    private final MarketProperties.TradingView config;
    private final ObjectMapper objectMapper;
    private final RestClient client;

    public TradingViewIdeaSource(MarketProperties properties, ObjectMapper objectMapper) {
        this.config = properties.getTradingview();
        this.objectMapper = objectMapper;
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.client = RestClient.builder()
                .requestFactory(factory)
                .defaultHeader("Content-Type", "application/json")
                .defaultHeader("Accept", "application/json")
                .defaultHeader("User-Agent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
                        + "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
                .build();
    }

    @Override
    public String name() {
        return "tradingview";
    }

    @Override
    public List<IdeaHit> ideas() {
        if (!config.isEnabled()) {
            return List.of();
        }
        Map<String, IdeaHit> out = new LinkedHashMap<>();
        for (MarketProperties.Screen screen : config.getScreens()) {
            try {
                String body = client.post().uri(config.getScanUrl()).body(request(screen)).retrieve().body(String.class);
                List<IdeaHit> hits = parse(objectMapper.readTree(body), "tradingview:" + screen.getName());
                hits.forEach(h -> out.putIfAbsent(h.symbol(), h));
                log.info("TradingView screen '{}' returned {} rows", screen.getName(), hits.size());
            } catch (Exception e) {
                log.warn("TradingView screen '{}' failed: {}", screen.getName(), e.getMessage());
            }
        }
        return new ArrayList<>(out.values());
    }

    /** Builds the scanner request body; package-private for tests. */
    static Map<String, Object> request(MarketProperties.Screen screen) {
        List<Map<String, Object>> filters = new ArrayList<>();
        for (MarketProperties.Filter f : screen.getFilters()) {
            filters.add(Map.of("left", f.getLeft(), "operation", f.getOperation(), "right", right(f.getRight())));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("columns", COLUMNS);
        body.put("filter", filters);
        body.put("markets", List.of("america"));
        body.put("symbols", Map.of("query", Map.of("types", List.of("stock"))));
        body.put("sort", Map.of("sortBy", screen.getSortBy(), "sortOrder", "desc"));
        body.put("range", List.of(0, Math.max(1, screen.getLimit())));
        return body;
    }

    /** "35,50" -> [35, 50]; "1000000" -> 1000000; "SMA50" -> "SMA50" (another column). */
    static Object right(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.contains(",")) {
            List<Object> parts = new ArrayList<>();
            for (String p : s.split(",")) {
                parts.add(right(p));
            }
            return parts;
        }
        try {
            double d = Double.parseDouble(s);
            return d == Math.rint(d) && Math.abs(d) < 9e15 ? (Object) (long) d : (Object) d;
        } catch (NumberFormatException e) {
            return s;
        }
    }

    /** Parses scanner rows; package-private for tests. */
    static List<IdeaHit> parse(JsonNode root, String source) {
        List<IdeaHit> hits = new ArrayList<>();
        for (JsonNode row : root.path("data")) {
            JsonNode d = row.path("d");
            String symbol = d.path(0).asString("").trim().toUpperCase(Locale.ROOT);
            if (symbol.isEmpty() || !symbol.matches("[A-Z][A-Z0-9.\\-]{0,9}")) {
                continue;
            }
            Map<String, String> attrs = new LinkedHashMap<>();
            for (int i = 1; i < COLUMNS.size() && i < d.size(); i++) {
                JsonNode v = d.get(i);
                if (v == null || v.isNull()) {
                    continue;
                }
                String col = COLUMNS.get(i);
                if (col.equals("earnings_release_next_date") && v.isNumber()) {
                    attrs.put("nextEarnings", Instant.ofEpochSecond(v.asLong()).atOffset(ZoneOffset.UTC).toLocalDate().toString());
                } else if (v.isNumber()) {
                    attrs.put(col, String.format(Locale.ROOT, "%.2f", v.asDouble()));
                } else {
                    attrs.put(col, v.asString(""));
                }
            }
            String exchange = row.path("s").asString("");
            if (exchange.contains(":")) {
                attrs.put("exchange", exchange.substring(0, exchange.indexOf(':')));
            }
            hits.add(new IdeaHit(symbol, source, attrs));
        }
        return hits;
    }
}
