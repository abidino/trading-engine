package com.trading.market.finnhub;

import com.trading.market.FundamentalsProvider;
import com.trading.market.MarketProperties;
import com.trading.market.model.Fundamentals;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finnhub free tier: company profile, key metrics, analyst recommendation trend and the next
 * earnings date. Results are cached per symbol per New York calendar day, and calls are spaced
 * to respect the 60 calls/minute limit (4 calls per symbol on a cache miss).
 */
@Slf4j
public class FinnhubFundamentalsProvider implements FundamentalsProvider {

    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    private final MarketProperties.Finnhub config;
    private final ObjectMapper objectMapper;
    private final RestClient client;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();
    private final Object rateLock = new Object();
    private long lastCallAt = 0;

    private record Cached(LocalDate day, Fundamentals value) {
    }

    public FinnhubFundamentalsProvider(MarketProperties properties, ObjectMapper objectMapper) {
        this.config = properties.getFinnhub();
        this.objectMapper = objectMapper;
        if (config.getApiKey() == null || config.getApiKey().isBlank()) {
            throw new IllegalStateException("market.finnhub.api-key is not configured");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(20));
        this.client = RestClient.builder().requestFactory(factory).build();
    }

    @Override
    public Fundamentals fundamentals(String symbol) {
        LocalDate today = LocalDate.now(NEW_YORK);
        Cached c = cache.get(symbol);
        if (c != null && c.day().equals(today)) {
            return c.value();
        }
        Fundamentals f = load(symbol, today);
        cache.put(symbol, new Cached(today, f));
        return f;
    }

    private Fundamentals load(String symbol, LocalDate today) {
        try {
            JsonNode profile = call("/stock/profile2", Map.of("symbol", symbol));
            JsonNode metric = call("/stock/metric", Map.of("symbol", symbol, "metric", "all")).path("metric");
            JsonNode recs = call("/stock/recommendation", Map.of("symbol", symbol));
            JsonNode earnings = call("/calendar/earnings", Map.of(
                    "symbol", symbol, "from", today.toString(), "to", today.plusDays(90).toString()));

            JsonNode latestRec = recs.isArray() && !recs.isEmpty() ? recs.get(0) : null;
            LocalDate nextEarnings = null;
            String nextEarningsHour = null;
            for (JsonNode e : earnings.path("earningsCalendar")) {
                LocalDate d = LocalDate.parse(e.path("date").asString());
                if (!d.isBefore(today) && (nextEarnings == null || d.isBefore(nextEarnings))) {
                    nextEarnings = d;
                    String hour = e.path("hour").asString("").trim().toLowerCase(java.util.Locale.ROOT);
                    nextEarningsHour = hour.isEmpty() ? null : hour;
                }
            }
            return new Fundamentals(
                    symbol,
                    text(profile, "name"),
                    text(profile, "finnhubIndustry"),
                    num(profile, "marketCapitalization"),
                    num(metric, "peTTM"),
                    num(metric, "psTTM"),
                    num(metric, "epsGrowthTTMYoy"),
                    num(metric, "revenueGrowthTTMYoy"),
                    num(metric, "grossMarginTTM"),
                    num(metric, "netProfitMarginTTM"),
                    num(metric, "roeTTM"),
                    num(metric, "totalDebt/totalEquityQuarterly"),
                    num(metric, "beta"),
                    num(metric, "52WeekHigh"),
                    num(metric, "52WeekLow"),
                    latestRec == null ? null : latestRec.path("strongBuy").asInt(),
                    latestRec == null ? null : latestRec.path("buy").asInt(),
                    latestRec == null ? null : latestRec.path("hold").asInt(),
                    latestRec == null ? null : latestRec.path("sell").asInt(),
                    latestRec == null ? null : latestRec.path("strongSell").asInt(),
                    nextEarnings,
                    nextEarningsHour);
        } catch (Exception e) {
            log.warn("Finnhub fundamentals failed for {}: {}", symbol, e.getMessage());
            return Fundamentals.empty(symbol);
        }
    }

    private JsonNode call(String path, Map<String, String> params) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(config.getBaseUrl() + path);
        params.forEach(b::queryParam);
        b.queryParam("token", config.getApiKey());
        URI uri = b.encode().build().toUri();
        for (int attempt = 1; attempt <= 3; attempt++) {
            throttle();
            try {
                String body = client.get().uri(uri).retrieve().body(String.class);
                return objectMapper.readTree(body == null ? "{}" : body);
            } catch (HttpClientErrorException.TooManyRequests e) {
                log.warn("Finnhub 429 on {} — backing off", path);
                sleep(5000L * attempt);
            }
        }
        throw new IllegalStateException("Finnhub rate limit persisted for " + path);
    }

    private void throttle() {
        synchronized (rateLock) {
            long wait = lastCallAt + config.getMinIntervalMs() - System.currentTimeMillis();
            if (wait > 0) {
                sleep(wait);
            }
            lastCallAt = System.currentTimeMillis();
        }
    }

    private static String text(JsonNode n, String field) {
        String s = n.path(field).asString("");
        return s.isBlank() ? null : s;
    }

    private static Double num(JsonNode n, String field) {
        JsonNode v = n.path(field);
        return v.isNumber() ? v.asDouble() : null;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
