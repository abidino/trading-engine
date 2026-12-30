package com.trading.fund.engine;

import com.trading.fund.agent.ChiefInvestmentOfficerAgent;
import com.trading.fund.agent.CycleContext;
import com.trading.fund.agent.Prompts;
import com.trading.fund.domain.FundAccount;
import com.trading.fund.domain.FundEvent;
import com.trading.fund.domain.FundMemo;
import com.trading.fund.domain.NavSnapshot;
import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeDecision;
import com.trading.fund.repo.FundEventRepository;
import com.trading.fund.repo.FundMemoRepository;
import com.trading.fund.repo.NavSnapshotRepository;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.fund.repo.TradeRepository;
import com.trading.market.model.Quote;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * End of the trading day: values the fund, stores the NAV next to the benchmark, scores older
 * decisions against what the market did, and has the CIO write the daily note.
 */
@Slf4j
@Service
public class DailyCloseRunner {

    private final FundProperties props;
    private final MarketService market;
    private final FundLedger ledger;
    private final NavSnapshotRepository navRepository;
    private final TradeDecisionRepository decisionRepository;
    private final TradeRepository tradeRepository;
    private final FundMemoRepository memoRepository;
    private final FundEventRepository eventRepository;
    private final ChiefInvestmentOfficerAgent cio;
    private final Journal journal;
    private final ZoneId zone;

    public DailyCloseRunner(FundProperties props, MarketService market, FundLedger ledger,
                            NavSnapshotRepository navRepository, TradeDecisionRepository decisionRepository,
                            TradeRepository tradeRepository, FundMemoRepository memoRepository,
                            FundEventRepository eventRepository, ChiefInvestmentOfficerAgent cio, Journal journal) {
        this.props = props;
        this.market = market;
        this.ledger = ledger;
        this.navRepository = navRepository;
        this.decisionRepository = decisionRepository;
        this.tradeRepository = tradeRepository;
        this.memoRepository = memoRepository;
        this.eventRepository = eventRepository;
        this.cio = cio;
        this.journal = journal;
        this.zone = ZoneId.of(props.getTimezone());
    }

    public String run(CycleContext ctx) {
        LocalDate today = LocalDate.now(zone);
        String benchmark = props.getBenchmark();
        Set<String> symbols = new HashSet<>();
        ledger.positions().forEach(p -> symbols.add(p.getSymbol()));
        symbols.add(benchmark);
        Map<String, Quote> quotes = market.quotes(symbols);
        FundSnapshot fund = ledger.markToMarket(quotes);
        Quote bq = quotes.get(benchmark);
        if (bq != null) {
            ledger.anchorBenchmark(BigDecimal.valueOf(bq.price()));
        }
        FundAccount account = ledger.account();

        NavSnapshot nav = navRepository.findByAsOfDate(today).orElseGet(NavSnapshot::new);
        nav.setAsOfDate(today);
        nav.setCash(fund.cash());
        nav.setPositionsValue(fund.positionsValue());
        nav.setEquity(fund.equity());
        if (bq != null && account.getBenchmarkStartPrice() != null) {
            nav.setBenchmarkPrice(BigDecimal.valueOf(bq.price()));
            nav.setBenchmarkEquity(account.getStartingCash()
                    .multiply(BigDecimal.valueOf(bq.price()))
                    .divide(account.getBenchmarkStartPrice(), 4, RoundingMode.HALF_UP));
        }
        nav.setCreatedAt(Instant.now());
        navRepository.save(nav);

        int evaluated = evaluateDecisions(ctx, bq);

        String report = dayReport(today, fund, nav, account);
        try {
            ChiefInvestmentOfficerAgent.Memo memo = cio.dailyMemo(ctx, report);
            FundMemo m = new FundMemo();
            m.setCycleId(ctx.cycleId());
            m.setKind("DAILY");
            m.setTitle(today + " — " + memo.title());
            m.setBody(memo.body());
            m.setCreatedAt(Instant.now());
            memoRepository.save(m);
        } catch (Exception e) {
            journal.warn(ctx.cycleId(), "DAILY_MEMO_FAILED", null, e.getMessage());
        }
        return String.format(Locale.ROOT, "NAV %s (benchmark-equivalent %s), %d decisions scored.",
                fund.equity(), nav.getBenchmarkEquity() == null ? "-" : nav.getBenchmarkEquity().setScale(2, RoundingMode.HALF_UP),
                evaluated);
    }

    /** Scores decisions older than the evaluation horizon: symbol return and excess over the benchmark. */
    int evaluateDecisions(CycleContext ctx, Quote benchmarkQuote) {
        Instant cutoff = Instant.now().minus(props.getAnalysis().getEvaluationHorizonDays(), ChronoUnit.DAYS);
        List<TradeDecision> due = decisionRepository.findByEvaluatedAtIsNullAndCreatedAtBefore(cutoff).stream()
                .filter(d -> d.getPriceAtDecision() != null)
                .toList();
        if (due.isEmpty()) {
            return 0;
        }
        Map<String, Quote> quotes = market.quotes(due.stream().map(TradeDecision::getSymbol).distinct().toList());
        int n = 0;
        for (TradeDecision d : due) {
            Quote q = quotes.get(d.getSymbol());
            if (q == null) {
                continue;
            }
            double ret = (q.price() / d.getPriceAtDecision().doubleValue() - 1) * 100;
            d.setEvalPrice(BigDecimal.valueOf(q.price()));
            d.setEvalReturnPct(BigDecimal.valueOf(ret).setScale(4, RoundingMode.HALF_UP));
            if (benchmarkQuote != null && d.getBenchmarkPriceAtDecision() != null) {
                double bret = (benchmarkQuote.price() / d.getBenchmarkPriceAtDecision().doubleValue() - 1) * 100;
                d.setEvalBenchmarkPrice(BigDecimal.valueOf(benchmarkQuote.price()));
                d.setEvalExcessPct(BigDecimal.valueOf(ret - bret).setScale(4, RoundingMode.HALF_UP));
            }
            d.setEvaluatedAt(Instant.now());
            n++;
        }
        decisionRepository.saveAll(due);
        journal.info(ctx.cycleId(), "DECISIONS_SCORED", null, n + " decisions scored against the benchmark");
        return n;
    }

    private String dayReport(LocalDate today, FundSnapshot fund, NavSnapshot nav, FundAccount account) {
        Instant start = today.atStartOfDay(zone).toInstant();
        List<NavSnapshot> navs = navRepository.findAllByOrderByAsOfDateAsc();
        NavSnapshot prev = null;
        for (NavSnapshot s : navs) {
            if (s.getAsOfDate().isBefore(today)) {
                prev = s;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Date: ").append(today).append('\n');
        sb.append("## Fund now\n").append(Prompts.fund(fund)).append("\n\n");
        sb.append(String.format(Locale.ROOT, "Inception %s with %s USD. Equity now %s USD.%n",
                account.getInceptionAt(), account.getStartingCash(), fund.equity()));
        if (nav.getBenchmarkEquity() != null) {
            sb.append(String.format(Locale.ROOT, "The same starting cash in %s would be worth %s USD.%n",
                    account.getBenchmarkSymbol(), nav.getBenchmarkEquity().setScale(2, RoundingMode.HALF_UP)));
        }
        if (prev != null) {
            sb.append(String.format(Locale.ROOT, "Fund today: %+.2f%%", pct(fund.equity(), prev.getEquity())));
            if (prev.getBenchmarkPrice() != null && nav.getBenchmarkPrice() != null) {
                sb.append(String.format(Locale.ROOT, " | %s today: %+.2f%%", account.getBenchmarkSymbol(),
                        pct(nav.getBenchmarkPrice(), prev.getBenchmarkPrice())));
            }
            sb.append('\n');
        }
        sb.append("\n## Trades today\n");
        List<Trade> trades = tradeRepository.findByExecutedAtAfterOrderByExecutedAtAsc(start);
        if (trades.isEmpty()) {
            sb.append("None.\n");
        }
        for (Trade t : trades) {
            sb.append(String.format(Locale.ROOT, "- %s %s %s @ %s (%s)%s%n", t.getSide(), t.getSymbol(),
                    t.getQuantity().stripTrailingZeros().toPlainString(), Prompts.n2(t.getPrice()), t.getReason(),
                    t.getRealizedPnl() == null ? "" : ", realized P/L " + t.getRealizedPnl()));
        }
        sb.append("\n## Decisions today\n");
        List<TradeDecision> decisions = decisionRepository.findByCreatedAtAfterOrderByCreatedAtAsc(start);
        if (decisions.isEmpty()) {
            sb.append("None.\n");
        }
        for (TradeDecision d : decisions) {
            sb.append(String.format(Locale.ROOT, "- %s %s -> %s (%s). Thesis: %s%n", d.getAction(), d.getSymbol(),
                    d.getStatus(), d.getStatusReason() == null ? "" : Prompts.truncate(d.getStatusReason(), 160),
                    Prompts.truncate(d.getPmThesis(), 200)));
        }
        sb.append("\n## Notable events today\n");
        List<FundEvent> events = new ArrayList<>();
        for (FundEvent e : eventRepository.findAllByOrderByCreatedAtDesc(PageRequest.of(0, 60))) {
            if (e.getCreatedAt().isAfter(start) && !"INFO".equals(e.getSeverity())
                    || e.getCreatedAt().isAfter(start) && e.getEventType().contains("STOP")) {
                events.add(e);
            }
        }
        if (events.isEmpty()) {
            sb.append("None.\n");
        }
        for (FundEvent e : events) {
            sb.append("- ").append(e.getEventType()).append(' ')
                    .append(e.getSymbol() == null ? "" : e.getSymbol() + " ").append(Prompts.truncate(e.getMessage(), 200)).append('\n');
        }
        return sb.toString();
    }

    private static double pct(BigDecimal now, BigDecimal before) {
        return (now.doubleValue() / before.doubleValue() - 1) * 100;
    }
}
