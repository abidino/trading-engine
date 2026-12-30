package com.trading.market.alpaca;

import com.trading.market.MarketDataProvider;
import com.trading.market.MarketProperties;
import com.trading.market.model.AssetInfo;
import com.trading.market.model.Bar;
import com.trading.market.model.MarketClock;
import com.trading.market.model.NewsItem;
import com.trading.market.model.Quote;
import com.trading.market.model.TradingDay;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Alpaca market data (free Basic plan) + paper-account clock/calendar/assets.
 *
 * <ul>
 *   <li>Live quotes use the IEX feed (the only real-time feed on the free plan).</li>
 *   <li>Daily bars use the SIP feed with an end time 16 minutes in the past — the free plan
 *       allows full-market SIP history as long as the window ends 15+ minutes ago, which gives
 *       true volumes instead of IEX's ~2.5% slice.</li>
 * </ul>
 */
@Slf4j
public class AlpacaMarketDataProvider implements MarketDataProvider {

    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final int MAX_ATTEMPTS = 3;
    private static final int SYMBOLS_PER_REQUEST = 50;

    private final MarketProperties.Alpaca config;
    private final ObjectMapper objectMapper;
    private final RestClient trading;
    private final RestClient data;
    private final Map<String, Optional<AssetInfo>> assetCache = new ConcurrentHashMap<>();

    public AlpacaMarketDataProvider(MarketProperties properties, ObjectMapper objectMapper) {
        this.config = properties.getAlpaca();
        this.objectMapper = objectMapper;
        if (config.getKeyId() == null || config.getKeyId().isBlank()) {
            throw new IllegalStateException("market.alpaca.key-id is not configured");
        }
        HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(30));
        this.trading = client(factory, config.getTradingUrl());
        this.data = client(factory, config.getDataUrl());
    }

    private RestClient client(JdkClientHttpRequestFactory factory, String baseUrl) {
        return RestClient.builder()
                .requestFactory(factory)
                .baseUrl(baseUrl)
                .defaultHeader("APCA-API-KEY-ID", config.getKeyId())
                .defaultHeader("APCA-API-SECRET-KEY", config.getSecretKey())
                .defaultHeader("Accept", "application/json")
                .build();
    }

    // ---------------------------------------------------------------- calendar

    @Override
    public MarketClock clock() {
        JsonNode n = get(trading, URI.create(config.getTradingUrl() + "/v2/clock"));
        return new MarketClock(
                n.path("is_open").asBoolean(false),
                OffsetDateTime.parse(n.path("timestamp").asString()).toInstant(),
                OffsetDateTime.parse(n.path("next_open").asString()).toInstant(),
                OffsetDateTime.parse(n.path("next_close").asString()).toInstant());
    }

    @Override
    public List<TradingDay> calendar(LocalDate from, LocalDate to) {
        URI uri = UriComponentsBuilder.fromUriString(config.getTradingUrl() + "/v2/calendar")
                .queryParam("start", from).queryParam("end", to).build().toUri();
        JsonNode arr = get(trading, uri);
        List<TradingDay> days = new ArrayList<>();
        for (JsonNode d : arr) {
            days.add(new TradingDay(
                    LocalDate.parse(d.path("date").asString()),
                    LocalTime.parse(d.path("open").asString()),
                    LocalTime.parse(d.path("close").asString())));
        }
        return days;
    }

    @Override
    public Optional<AssetInfo> asset(String symbol) {
        return assetCache.computeIfAbsent(symbol, s -> {
            try {
                JsonNode n = get(trading, URI.create(config.getTradingUrl() + "/v2/assets/" + s));
                return Optional.of(new AssetInfo(
                        n.path("symbol").asString(s),
                        n.path("name").asString(""),
                        n.path("exchange").asString(""),
                        n.path("tradable").asBoolean(false) && "active".equals(n.path("status").asString("")),
                        n.path("fractionable").asBoolean(false)));
            } catch (HttpClientErrorException.NotFound e) {
                return Optional.empty();
            }
        });
    }

    // ---------------------------------------------------------------- prices

    @Override
    public Map<String, List<Bar>> dailyBars(Collection<String> symbols, int calendarDays) {
        Map<String, List<Bar>> out = new LinkedHashMap<>();
        List<String> all = new ArrayList<>(new LinkedHashSet<>(symbols));
        Instant end = Instant.now().minus(16, ChronoUnit.MINUTES);
        LocalDate start = LocalDate.now(NEW_YORK).minusDays(calendarDays);
        for (int i = 0; i < all.size(); i += SYMBOLS_PER_REQUEST) {
            List<String> chunk = all.subList(i, Math.min(all.size(), i + SYMBOLS_PER_REQUEST));
            String pageToken = null;
            do {
                UriComponentsBuilder b = UriComponentsBuilder.fromUriString(config.getDataUrl() + "/v2/stocks/bars")
                        .queryParam("symbols", String.join(",", chunk))
                        .queryParam("timeframe", "1Day")
                        .queryParam("start", start.toString())
                        .queryParam("end", end.truncatedTo(ChronoUnit.SECONDS).toString())
                        .queryParam("adjustment", "all")
                        .queryParam("feed", config.getHistoricalFeed())
                        .queryParam("limit", 10000);
                if (pageToken != null) {
                    b.queryParam("page_token", pageToken);
                }
                JsonNode root = get(data, b.encode().build().toUri());
                JsonNode bars = root.path("bars");
                for (Map.Entry<String, JsonNode> e : bars.properties()) {
                    List<Bar> list = out.computeIfAbsent(e.getKey(), k -> new ArrayList<>());
                    for (JsonNode bar : e.getValue()) {
                        list.add(new Bar(
                                OffsetDateTime.parse(bar.path("t").asString()).atZoneSameInstant(NEW_YORK).toLocalDate(),
                                bar.path("o").asDouble(), bar.path("h").asDouble(),
                                bar.path("l").asDouble(), bar.path("c").asDouble(),
                                bar.path("v").asLong()));
                    }
                }
                String next = root.path("next_page_token").asString(null);
                pageToken = next == null || next.isBlank() ? null : next;
            } while (pageToken != null);
        }
        return out;
    }

    @Override
    public Map<String, Quote> quotes(Collection<String> symbols) {
        Map<String, Quote> out = new LinkedHashMap<>();
        List<String> all = new ArrayList<>(new LinkedHashSet<>(symbols));
        for (int i = 0; i < all.size(); i += SYMBOLS_PER_REQUEST) {
            List<String> chunk = all.subList(i, Math.min(all.size(), i + SYMBOLS_PER_REQUEST));
            URI uri = UriComponentsBuilder.fromUriString(config.getDataUrl() + "/v2/stocks/snapshots")
                    .queryParam("symbols", String.join(",", chunk))
                    .queryParam("feed", config.getLiveFeed())
                    .encode().build().toUri();
            JsonNode root = get(data, uri);
            for (Map.Entry<String, JsonNode> e : root.properties()) {
                Quote q = toQuote(e.getKey(), e.getValue());
                if (q != null) {
                    out.put(e.getKey(), q);
                }
            }
        }
        return out;
    }

    private Quote toQuote(String symbol, JsonNode s) {
        if (s == null || s.isNull() || s.isMissingNode()) {
            return null;
        }
        JsonNode trade = s.path("latestTrade");
        JsonNode daily = s.path("dailyBar");
        JsonNode prev = s.path("prevDailyBar");
        double price = trade.path("p").asDouble(0);
        Instant asOf = trade.has("t") ? OffsetDateTime.parse(trade.path("t").asString()).toInstant() : Instant.now();
        if (price <= 0) {
            price = daily.path("c").asDouble(0);
        }
        if (price <= 0) {
            return null;
        }
        double prevClose = prev.path("c").asDouble(0);
        double changePct = prevClose > 0 ? (price - prevClose) / prevClose * 100.0 : 0.0;
        return new Quote(symbol, price, prevClose, changePct,
                daily.path("h").asDouble(price), daily.path("l").asDouble(price),
                daily.path("v").asLong(0), asOf);
    }

    // ---------------------------------------------------------------- news + screeners

    @Override
    public List<NewsItem> news(String symbol, int limit) {
        UriComponentsBuilder b = UriComponentsBuilder.fromUriString(config.getDataUrl() + "/v1beta1/news")
                .queryParam("limit", Math.min(50, Math.max(1, limit)))
                .queryParam("sort", "desc");
        if (symbol != null) {
            b.queryParam("symbols", symbol);
        }
        URI uri = b.encode().build().toUri();
        JsonNode root = get(data, uri);
        List<NewsItem> items = new ArrayList<>();
        for (JsonNode n : root.path("news")) {
            List<String> syms = new ArrayList<>();
            n.path("symbols").forEach(x -> syms.add(x.asString()));
            items.add(new NewsItem(
                    OffsetDateTime.parse(n.path("created_at").asString()).toInstant(),
                    n.path("headline").asString(""),
                    n.path("summary").asString(""),
                    n.path("source").asString(""),
                    syms));
        }
        return items;
    }

    @Override
    public List<String> mostActives(int top) {
        URI uri = URI.create(config.getDataUrl() + "/v1beta1/screener/stocks/most-actives?by=volume&top=" + top);
        List<String> out = new ArrayList<>();
        get(data, uri).path("most_actives").forEach(n -> out.add(n.path("symbol").asString()));
        return out;
    }

    @Override
    public List<String> topGainers(int top) {
        URI uri = URI.create(config.getDataUrl() + "/v1beta1/screener/stocks/movers?top=" + top);
        List<String> out = new ArrayList<>();
        get(data, uri).path("gainers").forEach(n -> out.add(n.path("symbol").asString()));
        return out;
    }

    // ---------------------------------------------------------------- http

    private JsonNode get(RestClient client, URI uri) {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                String body = client.get().uri(uri).retrieve().body(String.class);
                return objectMapper.readTree(body == null ? "{}" : body);
            } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException | ResourceAccessException e) {
                last = e;
                log.warn("Alpaca transient failure on {} (attempt {}/{}): {}", uri.getPath(), attempt, MAX_ATTEMPTS, e.getMessage());
                sleep(1000L * attempt);
            }
        }
        throw last;
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
