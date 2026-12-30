package com.trading.fund.engine;

import com.trading.fund.agent.CycleContext;
import com.trading.fund.agent.PreOpenAgent;
import com.trading.fund.agent.Prompts;
import com.trading.fund.domain.DecisionStatus;
import com.trading.fund.domain.FundPosition;
import com.trading.fund.domain.TradeAction;
import com.trading.fund.domain.TradeDecision;
import com.trading.fund.repo.LessonRepository;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.market.MacroProvider;
import com.trading.market.model.Bar;
import com.trading.market.model.Fundamentals;
import com.trading.market.model.NewsItem;
import com.trading.market.model.Quote;
import com.trading.market.model.TradingDay;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The pre-open check (about 08:45 New York time): for every holding it gathers the last close, the
 * latest pre-market print, overnight news and the earnings date, asks {@link PreOpenAgent} for a plan,
 * and records it. Planned sales rest as PENDING decisions that {@link PlannedSales} fills at the first
 * regular-session price; tightened stops apply at once. Nothing is bought or sold here.
 */
@Slf4j
@Service
public class PreOpenRunner {

    private static final DateTimeFormatter PRINT_TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm 'ET'");

    private final FundProperties props;
    private final MarketService market;
    private final MacroProvider macro;
    private final FundLedger ledger;
    private final PaperBroker broker;
    private final PlannedSales plannedSales;
    private final Journal journal;
    private final PreOpenAgent agent;
    private final TradeDecisionRepository decisionRepository;
    private final LessonRepository lessonRepository;
    private final ZoneId zone;

    public PreOpenRunner(FundProperties props, MarketService market, MacroProvider macro, FundLedger ledger,
                         PaperBroker broker, PlannedSales plannedSales, Journal journal, PreOpenAgent agent,
                         TradeDecisionRepository decisionRepository, LessonRepository lessonRepository) {
        this.props = props;
        this.market = market;
        this.macro = macro;
        this.ledger = ledger;
        this.broker = broker;
        this.plannedSales = plannedSales;
        this.journal = journal;
        this.agent = agent;
        this.decisionRepository = decisionRepository;
        this.lessonRepository = lessonRepository;
        this.zone = ZoneId.of(props.getTimezone());
    }

    public String run(CycleContext ctx) {
        // Expire or cancel leftovers from an earlier plan before writing a new one.
        plannedSales.execute(ctx.cycleId());
        List<FundPosition> positions = ledger.positions();
        if (positions.isEmpty()) {
            return "No positions; nothing to plan before the open.";
        }
        LocalDate today = LocalDate.now(zone);
        TradingDay session = market.today();
        TradingDay next = market.nextTradingDay(today);
        String benchmark = props.getBenchmark();

        Set<String> symbols = new LinkedHashSet<>();
        positions.forEach(p -> symbols.add(p.getSymbol()));
        Set<String> withIndices = new LinkedHashSet<>(symbols);
        withIndices.add(benchmark);
        withIndices.add("QQQ");
        Map<String, Quote> quotes = market.quotes(withIndices);

        List<PreOpenAgent.Holding> holdings = new ArrayList<>();
        for (FundPosition p : positions) {
            String s = p.getSymbol();
            Bar close = lastBar(s);
            Quote q = quotes.get(s);
            Fundamentals f = safeFundamentals(s);
            LocalDate earnings = f == null ? null : f.nextEarningsDate();
            String hour = f == null ? null : f.nextEarningsHour();
            Instant closeAt = close == null ? null : close.date().atTime(16, 0).atZone(zone).toInstant();
            holdings.add(new PreOpenAgent.Holding(s, p.getQuantity().doubleValue(), p.getAvgCost().doubleValue(),
                    close == null ? null : close.close(), q == null ? null : q.price(),
                    q == null || q.asOf() == null ? null : PRINT_TIME.format(q.asOf().atZone(zone)),
                    dbl(p.getStopLoss()), dbl(p.getTakeProfit()), p.getSector(), p.getThesis(),
                    p.getOpenedAt().atZone(zone).toLocalDate().toString(),
                    EarningsWatch.describe(earnings, hour),
                    EarningsWatch.decisionRequired(earnings, hour, today, next == null ? null : next.date()),
                    news(s, closeAt)));
        }

        PreOpenAgent.Plan plan = agent.plan(ctx, holdings, marketContext(quotes, benchmark),
                lessonRepository.findByActiveTrueOrderByCreatedAtDesc());
        journal.info(ctx.cycleId(), "PRE_OPEN_SUMMARY", null, plan.summary() == null ? "(no summary)" : plan.summary());

        Instant expires = session == null
                ? Instant.now().plus(12, ChronoUnit.HOURS)
                : session.date().atTime(session.close()).atZone(zone).toInstant();
        Bar benchClose = lastBar(benchmark);
        int sales = 0;
        int stops = 0;
        int holds = 0;
        for (PreOpenAgent.Holding h : holdings) {
            PreOpenAgent.PlanItem item = plan.items().get(h.symbol());
            if (item == null) {
                journal.warn(ctx.cycleId(), "PRE_OPEN_NO_PLAN", h.symbol(), "No plan returned; holding as is.");
                holds++;
                continue;
            }
            String reason = item.reason() == null ? "(no reason given)" : item.reason();
            switch (item.action()) {
                case SELL, TRIM -> {
                    double fraction = item.action() == PreOpenAgent.Action.SELL ? 1.0
                            : com.trading.fund.agent.J.clamp(item.sellFraction(), 0.1, 0.9, 0.5);
                    TradeDecision d = new TradeDecision();
                    d.setCycleId(ctx.cycleId());
                    d.setSymbol(h.symbol());
                    d.setAction(fraction >= 0.999 ? TradeAction.SELL : TradeAction.TRIM);
                    d.setSellFraction(BigDecimal.valueOf(fraction));
                    d.setPmThesis("Pre-open check: " + reason);
                    d.setStatus(DecisionStatus.PENDING);
                    d.setStatusReason("Planned for the first regular-session price");
                    d.setExpiresAt(expires);
                    d.setPriceAtDecision(h.lastClose() == null ? null : BigDecimal.valueOf(h.lastClose()));
                    d.setBenchmarkPriceAtDecision(benchClose == null ? null : BigDecimal.valueOf(benchClose.close()));
                    d.setCreatedAt(Instant.now());
                    decisionRepository.save(d);
                    journal.info(ctx.cycleId(), "PRE_OPEN_SALE_PLANNED", h.symbol(), String.format(Locale.ROOT,
                            "%s %.0f%% at the open — %s", d.getAction(), fraction * 100, reason));
                    sales++;
                }
                case TIGHTEN_STOP -> {
                    if (tightenStop(ctx, h, item.newStop(), reason)) {
                        stops++;
                    } else {
                        holds++;
                    }
                }
                case HOLD -> {
                    journal.info(ctx.cycleId(), "PRE_OPEN_HOLD", h.symbol(), reason);
                    holds++;
                }
            }
        }
        return String.format(Locale.ROOT, "Pre-open check of %d holdings: %d sales planned for the open, %d stops tightened, %d held.",
                holdings.size(), sales, stops, holds);
    }

    private boolean tightenStop(CycleContext ctx, PreOpenAgent.Holding h, Double newStop, String reason) {
        Double reference = h.latestPrint() != null && h.lastClose() != null ? Math.min(h.latestPrint(), h.lastClose())
                : h.lastClose() != null ? h.lastClose() : h.latestPrint();
        boolean valid = newStop != null && newStop > 0
                && (h.stopLoss() == null || newStop > h.stopLoss())
                && (reference == null || newStop < reference);
        if (!valid) {
            journal.warn(ctx.cycleId(), "PRE_OPEN_STOP_IGNORED", h.symbol(), String.format(Locale.ROOT,
                    "New stop %s must be above the current stop %s and below the price %s; keeping the stop. Reason given: %s",
                    Prompts.n2(newStop), Prompts.n2(h.stopLoss()), Prompts.n2(reference), reason));
            return false;
        }
        broker.updateStops(h.symbol(), BigDecimal.valueOf(newStop), null, null);
        journal.info(ctx.cycleId(), "PRE_OPEN_STOP_TIGHTENED", h.symbol(), String.format(Locale.ROOT,
                "Stop %s -> %.2f — %s", Prompts.n2(h.stopLoss()), newStop, reason));
        return true;
    }

    private String marketContext(Map<String, Quote> quotes, String benchmark) {
        StringBuilder sb = new StringBuilder();
        for (String s : List.of(benchmark, "QQQ")) {
            Bar close = lastBar(s);
            Quote q = quotes.get(s);
            sb.append(String.format(Locale.ROOT, "%s: last close %s, latest print %s at %s%n", s,
                    close == null ? "-" : Prompts.n2(close.close()), q == null ? "-" : Prompts.n2(q.price()),
                    q == null || q.asOf() == null ? "-" : PRINT_TIME.format(q.asOf().atZone(zone))));
        }
        sb.append("(Pre-market prints are thin single-venue quotes: indicative only.)\n");
        try {
            sb.append("Headlines:\n").append(Prompts.news(macro.marketNews(12)));
        } catch (Exception e) {
            sb.append("Market headlines unavailable.");
        }
        return sb.toString().trim();
    }

    private String news(String symbol, Instant lastClose) {
        List<NewsItem> items = market.news(symbol, props.getAnalysis().getPreOpenNewsItems());
        if (items.isEmpty()) {
            return "No recent news.";
        }
        StringBuilder sb = new StringBuilder();
        for (NewsItem n : items) {
            boolean overnight = lastClose != null && n.publishedAt() != null && n.publishedAt().isAfter(lastClose);
            sb.append("- ").append(overnight ? "[SINCE LAST CLOSE] " : "")
                    .append(n.publishedAt() == null ? "" : PRINT_TIME.format(ZonedDateTime.ofInstant(n.publishedAt(), zone)))
                    .append(' ').append(n.headline());
            if (n.summary() != null && !n.summary().isBlank()) {
                sb.append(" — ").append(Prompts.truncate(n.summary(), 250));
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    /** The last completed regular session's bar (a partial bar for today, if any, is skipped). */
    private Bar lastBar(String symbol) {
        try {
            LocalDate today = LocalDate.now(zone);
            List<Bar> bars = market.recentBars(symbol, 3);
            for (int i = bars.size() - 1; i >= 0; i--) {
                if (bars.get(i).date().isBefore(today)) {
                    return bars.get(i);
                }
            }
            return null;
        } catch (Exception e) {
            log.warn("pre-open: no daily bar for {}: {}", symbol, e.getMessage());
            return null;
        }
    }

    private Fundamentals safeFundamentals(String symbol) {
        try {
            return market.fundamentals(symbol);
        } catch (Exception e) {
            log.warn("pre-open: fundamentals failed for {}: {}", symbol, e.getMessage());
            return null;
        }
    }

    private static Double dbl(BigDecimal v) {
        return v == null ? null : v.doubleValue();
    }
}
