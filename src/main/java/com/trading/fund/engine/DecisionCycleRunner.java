package com.trading.fund.engine;

import com.trading.fund.agent.AnalystView;
import com.trading.fund.agent.ChiefInvestmentOfficerAgent;
import com.trading.fund.agent.CycleContext;
import com.trading.fund.agent.FundamentalAnalystAgent;
import com.trading.fund.agent.MacroAnalystAgent;
import com.trading.fund.agent.PortfolioManagerAgent;
import com.trading.fund.agent.Prompts;
import com.trading.fund.agent.RiskManagerAgent;
import com.trading.fund.agent.ScoutAgent;
import com.trading.fund.agent.TechnicalAnalystAgent;
import com.trading.fund.domain.AnalystReport;
import com.trading.fund.domain.Candidate;
import com.trading.fund.domain.CandidateStatus;
import com.trading.fund.domain.DecisionStatus;
import com.trading.fund.domain.FundMemo;
import com.trading.fund.domain.Lesson;
import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeAction;
import com.trading.fund.domain.TradeDecision;
import com.trading.fund.domain.TradeReason;
import com.trading.fund.domain.TradeSide;
import com.trading.fund.repo.AnalystReportRepository;
import com.trading.fund.repo.CandidateRepository;
import com.trading.fund.repo.FundMemoRepository;
import com.trading.fund.repo.LessonRepository;
import com.trading.fund.repo.NavSnapshotRepository;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.fund.repo.TradeRepository;
import com.trading.market.IdeaSource;
import com.trading.market.IdeaSources;
import com.trading.market.MacroProvider;
import com.trading.market.MarketDataProvider;
import com.trading.market.model.SocialBuzz;
import com.trading.market.model.AssetInfo;
import com.trading.market.model.Fundamentals;
import com.trading.market.model.IdeaHit;
import com.trading.market.model.MarketClock;
import com.trading.market.model.NewsItem;
import com.trading.market.model.Quote;
import com.trading.market.ta.Technicals;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

/**
 * The full multi-agent decision cycle:
 * <ol>
 *   <li>Mark the fund to market and read the market regime (SPY, QQQ).</li>
 *   <li>SCOUT (morning only): screen ideas, filter by code, rank, let the scout pick candidates.</li>
 *   <li>TECHNICAL and FUNDAMENTAL analysts on every held name and candidate, in parallel.</li>
 *   <li>PORTFOLIO MANAGER proposes orders.</li>
 *   <li>Hard {@link RiskRules} cap or block orders.</li>
 *   <li>RISK MANAGER approves, reduces or rejects.</li>
 *   <li>CIO signs off (may veto) and writes the cycle memo.</li>
 *   <li>{@link PaperBroker} executes sells, then buys.</li>
 * </ol>
 * Every step is persisted: agent calls, analyst reports, decisions with each reviewer's verdict,
 * trades, and journal events.
 */
@Slf4j
@Service
public class DecisionCycleRunner {

    private static final Set<String> US_EXCHANGES = Set.of("NYSE", "NASDAQ", "ARCA", "AMEX", "BATS");
    private static final String QQQ = "QQQ";

    private final FundProperties props;
    private final MarketService market;
    private final MarketDataProvider rawMarket;
    private final List<IdeaSource> ideaSources;
    private final FundLedger ledger;
    private final PaperBroker broker;
    private final Journal journal;
    private final ScoutAgent scout;
    private final TechnicalAnalystAgent technicalAnalyst;
    private final FundamentalAnalystAgent fundamentalAnalyst;
    private final PortfolioManagerAgent portfolioManager;
    private final RiskManagerAgent riskManager;
    private final ChiefInvestmentOfficerAgent cio;
    private final MacroAnalystAgent macroAnalyst;
    private final MacroProvider macro;
    private final CandidateRepository candidateRepository;
    private final AnalystReportRepository reportRepository;
    private final TradeDecisionRepository decisionRepository;
    private final TradeRepository tradeRepository;
    private final LessonRepository lessonRepository;
    private final FundMemoRepository memoRepository;
    private final NavSnapshotRepository navRepository;
    private final PlannedSales plannedSales;
    private final ObjectMapper objectMapper;
    private final ZoneId zone;

    public DecisionCycleRunner(FundProperties props, MarketService market, MarketDataProvider rawMarket,
                               IdeaSources ideaSources, FundLedger ledger, PaperBroker broker, Journal journal,
                               ScoutAgent scout, TechnicalAnalystAgent technicalAnalyst,
                               FundamentalAnalystAgent fundamentalAnalyst, PortfolioManagerAgent portfolioManager,
                               RiskManagerAgent riskManager, ChiefInvestmentOfficerAgent cio,
                               MacroAnalystAgent macroAnalyst, MacroProvider macro,
                               CandidateRepository candidateRepository, AnalystReportRepository reportRepository,
                               TradeDecisionRepository decisionRepository, TradeRepository tradeRepository,
                               LessonRepository lessonRepository, FundMemoRepository memoRepository,
                               NavSnapshotRepository navRepository, PlannedSales plannedSales, ObjectMapper objectMapper) {
        this.props = props;
        this.market = market;
        this.rawMarket = rawMarket;
        this.ideaSources = ideaSources.all();
        this.ledger = ledger;
        this.broker = broker;
        this.journal = journal;
        this.scout = scout;
        this.technicalAnalyst = technicalAnalyst;
        this.fundamentalAnalyst = fundamentalAnalyst;
        this.portfolioManager = portfolioManager;
        this.riskManager = riskManager;
        this.cio = cio;
        this.macroAnalyst = macroAnalyst;
        this.macro = macro;
        this.candidateRepository = candidateRepository;
        this.reportRepository = reportRepository;
        this.decisionRepository = decisionRepository;
        this.tradeRepository = tradeRepository;
        this.lessonRepository = lessonRepository;
        this.memoRepository = memoRepository;
        this.navRepository = navRepository;
        this.plannedSales = plannedSales;
        this.objectMapper = objectMapper;
        this.zone = ZoneId.of(props.getTimezone());
    }

    /** Options for one run. {@code holdingsOnly} restricts analysis to held names (event cycles). */
    public record Options(String label, boolean forceScout, boolean holdingsOnly) {
    }

    public String run(CycleContext ctx, Options options) {
        UUID cycleId = ctx.cycleId();
        LocalDate today = LocalDate.now(zone);
        MarketClock clock = market.clock();
        boolean canExecute = clock.open() || !props.getExecution().isRequireMarketOpen();
        String benchmark = props.getBenchmark();

        // 0) Sales the pre-open check planned fill before anything else is decided.
        plannedSales.execute(cycleId);

        // 1) Mark to market + regime
        Set<String> held = ledger.positions().stream().map(p -> p.getSymbol()).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> quoteSymbols = new LinkedHashSet<>(held);
        quoteSymbols.add(benchmark);
        quoteSymbols.add(QQQ);
        Map<String, Quote> quotes = new HashMap<>(market.quotes(quoteSymbols));
        FundSnapshot fund = ledger.markToMarket(quotes);
        ensureBenchmarkAnchor(quotes.get(benchmark));
        List<Lesson> lessons = lessonRepository.findByActiveTrueOrderByCreatedAtDesc();
        Map<String, SocialBuzz> buzz = socialBuzz(cycleId);
        String indexTable = regime(quotes);
        String regime = indexTable + "\n\n" + marketBrief(ctx, indexTable, buzz, lessons);

        // 2) Scout
        if (!options.holdingsOnly() && (options.forceScout() || !scoutedToday(today))) {
            runScout(ctx, fund, regime, lessons, held, buzz);
        }

        // 3) Universe
        Map<String, Candidate> candidates = new LinkedHashMap<>();
        if (!options.holdingsOnly()) {
            for (Candidate c : candidateRepository.findByStatusOrderByScoutScoreDesc(CandidateStatus.ACTIVE)) {
                if (!held.contains(c.getSymbol())) {
                    candidates.put(c.getSymbol(), c);
                }
            }
        }
        Set<String> universe = new LinkedHashSet<>(held);
        universe.addAll(candidates.keySet());
        if (universe.isEmpty()) {
            journal.info(cycleId, "NOTHING_TO_ANALYZE", null, "No positions and no candidates — staying in cash.");
            return "No positions and no candidates; nothing to decide.";
        }
        quotes.putAll(market.quotes(universe));
        Map<String, Technicals> technicals = market.technicals(universe);

        // 4) Analysts (parallel)
        Map<String, AnalystView> taViews = new ConcurrentHashMap<>();
        Map<String, AnalystView> faViews = new ConcurrentHashMap<>();
        Map<String, Fundamentals> fundamentals = new ConcurrentHashMap<>();
        runAnalysts(ctx, universe, fund, quotes, technicals, regime, today, taViews, faViews, fundamentals, buzz);

        // 5) Portfolio manager
        var nextSession = market.nextTradingDay(today);
        Set<String> earningsAhead = new LinkedHashSet<>();
        List<PortfolioManagerAgent.Brief> briefs = new ArrayList<>();
        for (String s : universe) {
            Candidate c = candidates.get(s);
            Fundamentals f = fundamentals.get(s);
            boolean earningsDecision = held.contains(s) && f != null && EarningsWatch.decisionRequired(
                    f.nextEarningsDate(), f.nextEarningsHour(), today, nextSession == null ? null : nextSession.date());
            if (earningsDecision) {
                earningsAhead.add(s);
            }
            briefs.add(new PortfolioManagerAgent.Brief(s, held.contains(s), quotes.get(s), technicals.get(s),
                    taViews.get(s), faViews.get(s), c == null ? null : c.getScoutThesis(),
                    f == null ? null : f.nextEarningsDate(), f == null ? null : f.nextEarningsHour(), earningsDecision));
        }
        // Planned sales still waiting for a session price stay; only resting buy limits are re-decided.
        List<TradeDecision> resting = decisionRepository.findByStatusOrderByCreatedAtAsc(DecisionStatus.PENDING).stream()
                .filter(d -> d.getAction().isBuy()).toList();
        PortfolioManagerAgent.Plan plan = portfolioManager.decide(ctx, options.label(), fund, briefs, regime,
                lessons, limitsText(), pendingText(resting));
        for (TradeDecision old : resting) {
            old.setStatus(DecisionStatus.CANCELLED);
            old.setStatusReason("Replaced by the decision cycle at " + options.label());
        }
        decisionRepository.saveAll(resting);

        recordEarningsDecisions(cycleId, earningsAhead, plan, fundamentals);

        Double benchPrice = quotes.get(benchmark) == null ? null : quotes.get(benchmark).price();
        Map<String, TradeDecision> decisions = new LinkedHashMap<>();
        for (PortfolioManagerAgent.Order o : plan.orders()) {
            decisions.put(o.symbol(), newDecision(cycleId, o, quotes.get(o.symbol()), benchPrice));
        }
        for (String s : held) {
            if (!decisions.containsKey(s)) {
                decisions.put(s, newDecision(cycleId, new PortfolioManagerAgent.Order(s, TradeAction.HOLD, null, null,
                        null, null, null, 0.5, "No order returned by the portfolio manager (implicit hold)."),
                        quotes.get(s), benchPrice));
            }
        }

        // 6) Hard rules
        RiskRules rules = new RiskRules(props.getRisk(), props.getExecution());
        List<RiskRules.Proposal> proposals = plan.orders().stream()
                .map(o -> new RiskRules.Proposal(o.symbol(), o.action(), bd(o.notionalUsd()), o.sellFraction(),
                        bd(o.stopLoss()), bd(o.takeProfit()), o.conviction()))
                .toList();
        RiskRules.Facts facts = facts(quotes, technicals, fundamentals, fund, today);
        for (TradeDecision d : decisions.values()) {
            if (d.getLimitPrice() != null) {
                facts.prices().put(d.getSymbol(), d.getLimitPrice().doubleValue());
            }
        }
        Map<String, RiskRules.Result> ruleResults = new LinkedHashMap<>();
        for (RiskRules.Result r : rules.apply(proposals, fund, facts)) {
            ruleResults.put(r.symbol(), r);
            TradeDecision d = decisions.get(r.symbol());
            d.setRuleNotes(r.notesText());
            if (r.blocked()) {
                d.setStatus(DecisionStatus.REJECTED);
                d.setRiskVerdict("RULE_BLOCK");
                d.setStatusReason(r.notesText());
                journal.info(cycleId, "RULE_BLOCK", r.symbol(), r.notesText());
            } else if (r.action() == TradeAction.HOLD) {
                d.setStatus(DecisionStatus.HOLD);
                if (r.stopLoss() != null) {
                    broker.updateStops(r.symbol(), r.stopLoss(), null, null);
                    journal.info(cycleId, "STOP_RAISED", r.symbol(), "Stop raised to " + r.stopLoss());
                }
            } else {
                d.setAction(r.action());
                d.setApprovedNotional(r.notional());
                if (r.stopLoss() != null) d.setStopLoss(r.stopLoss());
                if (r.takeProfit() != null) d.setTakeProfit(r.takeProfit());
            }
        }
        decisionRepository.saveAll(decisions.values());

        List<RiskRules.Result> actionable = ruleResults.values().stream()
                .filter(r -> !r.blocked() && r.action() != TradeAction.HOLD).toList();

        // 7) Risk manager
        String riskAssessment = null;
        if (!actionable.isEmpty()) {
            riskAssessment = riskReview(ctx, fund, regime, lessons, actionable, decisions, quotes, technicals,
                    fundamentals, taViews, faViews);
        }

        // 8) CIO sign-off + memo
        List<TradeDecision> pending = decisions.values().stream()
                .filter(d -> d.getStatus() == DecisionStatus.PROPOSED).toList();
        signOff(ctx, options.label(), fund, regime, plan.marketView(), riskAssessment, pending, lessons);

        // 9) Execution
        int executed = 0;
        List<TradeDecision> approved = decisions.values().stream()
                .filter(d -> d.getStatus() == DecisionStatus.PROPOSED).toList();
        if (!approved.isEmpty()) {
            if (!canExecute) {
                for (TradeDecision d : approved) {
                    d.setStatus(DecisionStatus.SKIPPED);
                    d.setStatusReason("Market closed — not executed");
                }
                journal.warn(cycleId, "EXECUTION_SKIPPED", null, "Market closed; " + approved.size() + " approved orders not executed.");
            } else {
                executed = execute(ctx, approved, ruleResults, technicals, fundamentals);
            }
            decisionRepository.saveAll(approved);
        }

        long buys = decisions.values().stream().filter(d -> d.getAction().isBuy()).count();
        long sells = decisions.values().stream().filter(d -> d.getAction().isSell()).count();
        long rejected = decisions.values().stream().filter(d -> d.getStatus() == DecisionStatus.REJECTED).count();
        return String.format(Locale.ROOT,
                "Analysed %d symbols (%d held, %d candidates). PM proposed %d buys/adds and %d sells/trims; %d rejected; %d executed.",
                universe.size(), held.size(), candidates.size(), buys, sells, rejected, executed);
    }

    // ------------------------------------------------------------------ scout

    private boolean scoutedToday(LocalDate today) {
        Instant startOfDay = today.atStartOfDay(zone).toInstant();
        return candidateRepository.findAllByOrderByLastScoutedAtDesc().stream()
                .findFirst().map(c -> c.getLastScoutedAt().isAfter(startOfDay)).orElse(false);
    }

    private void runScout(CycleContext ctx, FundSnapshot fund, String regime, List<Lesson> lessons, Set<String> held,
                          Map<String, SocialBuzz> buzz) {
        UUID cycleId = ctx.cycleId();
        FundProperties.Risk risk = props.getRisk();
        Map<String, List<String>> sources = new LinkedHashMap<>();
        for (IdeaSource src : ideaSources) {
            try {
                List<IdeaHit> hits = src.ideas();
                journal.info(cycleId, "SCOUT_SOURCE", null, src.name() + " returned " + hits.size() + " ideas");
                for (IdeaHit h : hits) {
                    sources.computeIfAbsent(h.symbol(), k -> new ArrayList<>()).add(h.source());
                }
            } catch (Exception e) {
                journal.warn(cycleId, "SCOUT_SOURCE_FAILED", null, src.name() + ": " + e.getMessage());
            }
        }
        held.forEach(sources::remove);
        sources.remove(props.getBenchmark());
        if (sources.isEmpty()) {
            journal.warn(cycleId, "SCOUT_EMPTY", null, "No ideas from any source; keeping existing candidates.");
            return;
        }

        // Tradable US common stocks only.
        List<String> tradable = new ArrayList<>();
        for (String s : sources.keySet()) {
            if (s.length() > 6 || s.contains("/")) {
                continue;
            }
            try {
                Optional<AssetInfo> a = rawMarket.asset(s);
                if (a.isPresent() && a.get().tradable() && US_EXCHANGES.contains(a.get().exchange().toUpperCase(Locale.ROOT))) {
                    tradable.add(s);
                }
            } catch (Exception e) {
                log.debug("asset lookup failed for {}: {}", s, e.getMessage());
            }
        }

        // Price / liquidity filter and momentum ranking — all in code, no LLM.
        Map<String, Technicals> tech = market.technicals(tradable);
        List<Technicals> ranked = tech.values().stream()
                .filter(t -> t.bars() >= 60)
                .filter(t -> t.close() >= risk.getMinPrice())
                .filter(t -> t.avgDollarVolume20() != null && t.avgDollarVolume20() >= risk.getMinAvgDollarVolume())
                .sorted(Comparator.comparingDouble(Technicals::momentumScore).reversed())
                .limit(props.getScout().getMaxIdeasToRank())
                .toList();

        List<ScoutAgent.Idea> shortlist = new ArrayList<>();
        for (Technicals t : ranked) {
            if (shortlist.size() >= props.getScout().getShortlistSize()) {
                break;
            }
            Fundamentals f = market.fundamentals(t.symbol());
            if (f.marketCapMillions() != null && f.marketCapMillions() < risk.getMinMarketCapMillions()) {
                continue;
            }
            shortlist.add(new ScoutAgent.Idea(t.symbol(), String.join(",", sources.get(t.symbol())), t, f,
                    Prompts.social(buzz.get(t.symbol()))));
        }
        journal.info(cycleId, "SCOUT_FUNNEL", null, String.format(Locale.ROOT,
                "%d ideas -> %d tradable US -> %d pass price/liquidity -> %d shortlisted for the scout",
                sources.size(), tradable.size(), ranked.size(), shortlist.size()));
        if (shortlist.isEmpty()) {
            return;
        }

        ScoutAgent.Result result = scout.pick(ctx, shortlist, fund, regime, lessons, props.getScout().getMaxCandidates());
        Instant now = Instant.now();
        Set<String> picked = new HashSet<>();
        for (ScoutAgent.Pick p : result.picks()) {
            picked.add(p.symbol());
            Candidate c = candidateRepository.findBySymbol(p.symbol()).orElseGet(() -> {
                Candidate n = new Candidate();
                n.setSymbol(p.symbol());
                n.setFirstSeenAt(now);
                return n;
            });
            Technicals t = tech.get(p.symbol());
            c.setStatus(CandidateStatus.ACTIVE);
            c.setSources(String.join(",", sources.getOrDefault(p.symbol(), List.of())));
            c.setScoutScore(p.score());
            c.setScoutThesis(p.thesis());
            c.setMetrics(t == null ? null : toJson(t));
            c.setLastScoutedAt(now);
            c.setCycleId(cycleId);
            candidateRepository.save(c);
        }
        for (Candidate c : candidateRepository.findByStatusOrderByScoutScoreDesc(CandidateStatus.ACTIVE)) {
            if (!picked.contains(c.getSymbol())) {
                c.setStatus(CandidateStatus.DROPPED);
                candidateRepository.save(c);
            }
        }
        journal.info(cycleId, "SCOUT_PICKS", null, "Scout picked " + picked + ". " +
                (result.notes() == null ? "" : result.notes()));
    }

    // ------------------------------------------------------------------ analysts

    private void runAnalysts(CycleContext ctx, Set<String> universe, FundSnapshot fund, Map<String, Quote> quotes,
                             Map<String, Technicals> technicals, String regime, LocalDate today,
                             Map<String, AnalystView> taViews, Map<String, AnalystView> faViews,
                             Map<String, Fundamentals> fundamentals, Map<String, SocialBuzz> buzz) {
        Instant startOfDay = today.atStartOfDay(zone).toInstant();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<?>> futures = new ArrayList<>();
            for (String s : universe) {
                FundSnapshot.Holding holding = fund.holding(s);
                futures.add(pool.submit(() -> {
                    Technicals t = technicals.get(s);
                    if (t == null) {
                        journal.warn(ctx.cycleId(), "NO_PRICE_HISTORY", s, "No usable daily bars; technical analysis skipped.");
                    } else {
                        try {
                            AnalystView v = technicalAnalyst.analyze(ctx, s, t, quotes.get(s),
                                    market.recentBars(s, 15), holding, regime);
                            taViews.put(s, v);
                            saveReport(ctx, v, false);
                        } catch (Exception e) {
                            journal.warn(ctx.cycleId(), "ANALYST_FAILED", s, "Technical analyst: " + e.getMessage());
                        }
                    }
                    try {
                        Fundamentals f = market.fundamentals(s);
                        fundamentals.put(s, f);
                        List<NewsItem> news = market.news(s, props.getAnalysis().getNewsItems());
                        Optional<AnalystReport> earlier = reportRepository
                                .findFirstBySymbolAndAgentAndCreatedAtAfterOrderByCreatedAtDesc(s,
                                        FundamentalAnalystAgent.NAME, startOfDay);
                        Instant newestNews = news.stream().map(NewsItem::publishedAt).max(Comparator.naturalOrder()).orElse(Instant.EPOCH);
                        if (earlier.isPresent() && earlier.get().getPayload() != null
                                && newestNews.isBefore(earlier.get().getCreatedAt())) {
                            AnalystView reused = reuse(earlier.get());
                            faViews.put(s, reused);
                            saveReport(ctx, reused, true);
                        } else {
                            AnalystView v = fundamentalAnalyst.analyze(ctx, s, f, news, quotes.get(s), holding, today,
                                    Prompts.social(buzz.get(s)));
                            faViews.put(s, v);
                            saveReport(ctx, v, false);
                        }
                    } catch (Exception e) {
                        journal.warn(ctx.cycleId(), "ANALYST_FAILED", s, "Fundamental analyst: " + e.getMessage());
                    }
                    return null;
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception e) {
                    log.warn("analyst task failed: {}", e.getMessage());
                }
            }
        }
    }

    private AnalystView reuse(AnalystReport r) {
        try {
            return new AnalystView(r.getAgent(), r.getSymbol(), r.getStance(), r.getScore() == null ? 0 : r.getScore(),
                    r.getConviction() == null ? 0.5 : r.getConviction().doubleValue(), r.getSummary(),
                    objectMapper.readTree(r.getPayload()), r.getAgentCallId());
        } catch (Exception e) {
            throw new IllegalStateException("Cannot reuse report " + r.getId(), e);
        }
    }

    private void saveReport(CycleContext ctx, AnalystView v, boolean reused) {
        AnalystReport r = new AnalystReport();
        r.setCycleId(ctx.cycleId());
        r.setAgentCallId(v.callId());
        r.setAgent(v.agent());
        r.setSymbol(v.symbol());
        r.setStance(v.stance());
        r.setScore(v.score());
        r.setConviction(BigDecimal.valueOf(v.conviction()).setScale(4, RoundingMode.HALF_UP));
        r.setSummary(reused ? "(reused from earlier today — no newer news) " + v.summary() : v.summary());
        r.setPayload(v.payload() == null ? null : v.payload().toString());
        r.setCreatedAt(Instant.now());
        reportRepository.save(r);
    }

    // ------------------------------------------------------------------ review chain

    private String riskReview(CycleContext ctx, FundSnapshot fund, String regime, List<Lesson> lessons,
                              List<RiskRules.Result> actionable, Map<String, TradeDecision> decisions,
                              Map<String, Quote> quotes, Map<String, Technicals> technicals,
                              Map<String, Fundamentals> fundamentals, Map<String, AnalystView> taViews,
                              Map<String, AnalystView> faViews) {
        List<RiskManagerAgent.Item> items = new ArrayList<>();
        for (RiskRules.Result r : actionable) {
            TradeDecision d = decisions.get(r.symbol());
            Technicals t = technicals.get(r.symbol());
            Fundamentals f = fundamentals.get(r.symbol());
            Quote q = quotes.get(r.symbol());
            items.add(new RiskManagerAgent.Item(r.symbol(), r.action().name(),
                    r.notional() == null ? null : r.notional().doubleValue(),
                    r.action().isSell() ? r.sellFraction() : null,
                    d.getStopLoss() == null ? null : d.getStopLoss().doubleValue(),
                    d.getTakeProfit() == null ? null : d.getTakeProfit().doubleValue(),
                    d.getLimitPrice() == null ? null : d.getLimitPrice().doubleValue(),
                    d.getConviction() == null ? 0.5 : d.getConviction().doubleValue(),
                    q == null ? null : q.price(), t == null ? null : t.atrPct(),
                    f == null ? null : f.industry(),
                    f == null || f.nextEarningsDate() == null ? null : f.nextEarningsDate().toString(),
                    taViews.containsKey(r.symbol()) ? taViews.get(r.symbol()).stance() : "n/a",
                    faViews.containsKey(r.symbol()) ? faViews.get(r.symbol()).stance() : "n/a",
                    d.getPmThesis(), r.notesText()));
        }
        RiskManagerAgent.Review review;
        try {
            review = riskManager.review(ctx, fund, items, regime, lessons, limitsText());
        } catch (Exception e) {
            journal.error(ctx.cycleId(), "RISK_REVIEW_FAILED", null,
                    "Risk manager unavailable — buys are rejected, sells proceed. " + e.getMessage());
            for (RiskRules.Result r : actionable) {
                TradeDecision d = decisions.get(r.symbol());
                if (r.action().isBuy()) {
                    reject(d, "RISK_UNAVAILABLE", "Risk manager unavailable; buys are not allowed without a risk review");
                } else {
                    d.setRiskVerdict("APPROVE");
                    d.setRiskReason("Risk manager unavailable; risk-reducing order allowed");
                }
            }
            decisionRepository.saveAll(decisions.values());
            return null;
        }
        for (RiskRules.Result r : actionable) {
            TradeDecision d = decisions.get(r.symbol());
            RiskManagerAgent.Verdict v = review.verdicts().get(r.symbol());
            if (v == null) {
                if (r.action().isBuy()) {
                    reject(d, "NO_VERDICT", "Risk manager gave no verdict for this buy");
                } else {
                    d.setRiskVerdict("APPROVE");
                    d.setRiskReason("No verdict; risk-reducing order allowed by default");
                }
                continue;
            }
            d.setRiskVerdict(v.verdict());
            d.setRiskReason(v.reason());
            switch (v.verdict()) {
                case "REJECT" -> {
                    d.setStatus(DecisionStatus.REJECTED);
                    d.setStatusReason("Risk manager: " + v.reason());
                }
                case "REDUCE" -> {
                    if (r.action().isBuy() && v.approvedNotional() != null && r.notional() != null) {
                        BigDecimal reduced = BigDecimal.valueOf(v.approvedNotional()).min(r.notional())
                                .setScale(2, RoundingMode.DOWN);
                        if (reduced.doubleValue() < RiskRules.minimumOrder(props.getExecution())) {
                            d.setStatus(DecisionStatus.REJECTED);
                            d.setStatusReason("Risk manager reduced the order below the minimum size");
                        } else {
                            d.setApprovedNotional(reduced);
                        }
                    }
                }
                default -> {
                }
            }
        }
        decisionRepository.saveAll(decisions.values());
        return review.assessment();
    }

    private void signOff(CycleContext ctx, String label, FundSnapshot fund, String regime, String pmView,
                         String riskAssessment, List<TradeDecision> pending, List<Lesson> lessons) {
        StringBuilder orders = new StringBuilder();
        for (TradeDecision d : pending) {
            orders.append(String.format(Locale.ROOT,
                    "ORDER %s action=%s notional=%s limit=%s stop=%s target=%s conviction=%s%n  PM thesis: %s%n  rules: %s%n  risk manager: %s — %s%n",
                    d.getSymbol(), d.getAction(), Prompts.n2(d.getApprovedNotional()),
                    d.getLimitPrice() == null ? "market" : Prompts.n2(d.getLimitPrice()), Prompts.n2(d.getStopLoss()),
                    Prompts.n2(d.getTakeProfit()), Prompts.n2(d.getConviction()), Prompts.truncate(d.getPmThesis(), 500),
                    d.getRuleNotes() == null || d.getRuleNotes().isBlank() ? "none" : d.getRuleNotes(),
                    d.getRiskVerdict(), d.getRiskReason()));
        }
        ChiefInvestmentOfficerAgent.SignOff signOff;
        try {
            signOff = cio.signOff(ctx, label, fund, regime, pmView, riskAssessment, orders.toString(), lessons);
        } catch (Exception e) {
            journal.warn(ctx.cycleId(), "CIO_UNAVAILABLE", null,
                    "CIO sign-off failed; orders approved by risk review proceed. " + e.getMessage());
            pending.forEach(d -> {
                d.setCioVerdict("APPROVE");
                d.setCioReason("CIO unavailable; approved by default after risk review");
            });
            decisionRepository.saveAll(pending);
            return;
        }
        for (TradeDecision d : pending) {
            boolean ok = signOff.approved(d.getSymbol());
            d.setCioVerdict(ok ? "APPROVE" : "VETO");
            d.setCioReason(signOff.reason(d.getSymbol()));
            if (!ok) {
                d.setStatus(DecisionStatus.REJECTED);
                d.setStatusReason("CIO veto: " + signOff.reason(d.getSymbol()));
            }
        }
        decisionRepository.saveAll(pending);
        if (signOff.memo() != null) {
            FundMemo memo = new FundMemo();
            memo.setCycleId(ctx.cycleId());
            memo.setKind("CYCLE");
            memo.setTitle(label);
            memo.setBody(signOff.memo());
            memo.setCreatedAt(Instant.now());
            memoRepository.save(memo);
        }
    }

    // ------------------------------------------------------------------ execution

    private int execute(CycleContext ctx, List<TradeDecision> approved, Map<String, RiskRules.Result> ruleResults,
                        Map<String, Technicals> technicals, Map<String, Fundamentals> fundamentals) {
        Map<String, Quote> fresh = market.quotes(approved.stream().map(TradeDecision::getSymbol).toList());
        int executed = 0;
        List<TradeDecision> ordered = new ArrayList<>(approved);
        ordered.sort(Comparator.comparing((TradeDecision d) -> d.getAction().isBuy()));
        for (TradeDecision d : ordered) {
            Quote q = fresh.get(d.getSymbol());
            if (q == null) {
                d.setStatus(DecisionStatus.SKIPPED);
                d.setStatusReason("No live price at execution");
                continue;
            }
            if (props.getExecution().isRequireMarketOpen() && !market.regularSessionQuote(q)) {
                d.setStatus(DecisionStatus.SKIPPED);
                d.setStatusReason("No regular-session trade yet (last print " + q.asOf() + ")");
                journal.warn(ctx.cycleId(), "STALE_QUOTE", d.getSymbol(), d.getStatusReason());
                continue;
            }
            try {
                if (d.getAction().isBuy() && d.getLimitPrice() != null && q.price() > d.getLimitPrice().doubleValue()) {
                    d.setStatus(DecisionStatus.PENDING);
                    d.setExpiresAt(Instant.now().plus(30, ChronoUnit.HOURS));
                    d.setStatusReason(String.format(Locale.ROOT, "Limit buy resting at %s (market %s)",
                            Prompts.n2(d.getLimitPrice()), Prompts.n2(q.price())));
                    journal.info(ctx.cycleId(), "LIMIT_ORDER_PLACED", d.getSymbol(), d.getStatusReason());
                    continue;
                }
                Trade trade;
                if (d.getAction().isSell()) {
                    double fraction = ruleResults.get(d.getSymbol()).sellFraction();
                    trade = broker.sell(d.getSymbol(), fraction, q.price(), TradeReason.STRATEGY, d.getId(), ctx.cycleId());
                } else {
                    Technicals t = technicals.get(d.getSymbol());
                    Fundamentals f = fundamentals.get(d.getSymbol());
                    trade = broker.buy(new PaperBroker.BuyOrder(d.getSymbol(), d.getApprovedNotional(), q.price(),
                            d.getStopLoss(), d.getTakeProfit(),
                            t == null || t.atr14() == null ? null : BigDecimal.valueOf(t.atr14()),
                            f == null ? null : f.industry(), d.getPmThesis(), d.getId(), ctx.cycleId()));
                }
                d.setStatus(DecisionStatus.EXECUTED);
                d.setTradeId(trade.getId());
                d.setStatusReason(String.format(Locale.ROOT, "%s %s @ %s", trade.getSide(),
                        trade.getQuantity().stripTrailingZeros().toPlainString(), Prompts.n2(trade.getPrice())));
                executed++;
            } catch (Exception e) {
                d.setStatus(DecisionStatus.FAILED);
                d.setStatusReason("Execution failed: " + e.getMessage());
                journal.error(ctx.cycleId(), "EXECUTION_FAILED", d.getSymbol(), e.getMessage());
            }
        }
        return executed;
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Holdings that report before the next regular session must get an explicit decision; it is
     * journaled with the portfolio manager's reasoning, and a missing one is flagged.
     */
    private void recordEarningsDecisions(UUID cycleId, Set<String> earningsAhead, PortfolioManagerAgent.Plan plan,
                                         Map<String, Fundamentals> fundamentals) {
        for (String s : earningsAhead) {
            Fundamentals f = fundamentals.get(s);
            String when = EarningsWatch.describe(f.nextEarningsDate(), f.nextEarningsHour());
            Optional<PortfolioManagerAgent.Order> order = plan.orders().stream().filter(o -> o.symbol().equals(s)).findFirst();
            if (order.isEmpty()) {
                journal.warn(cycleId, "EARNINGS_UNADDRESSED", s, "Reports " + when
                        + " but the portfolio manager returned no order: holding through the report by default.");
            } else {
                PortfolioManagerAgent.Order o = order.get();
                journal.info(cycleId, "EARNINGS_DECISION", s, String.format(Locale.ROOT, "Reports %s: %s%s — %s", when,
                        o.action(), o.action() == TradeAction.TRIM && o.sellFraction() != null
                                ? String.format(Locale.ROOT, " %.0f%%", o.sellFraction() * 100) : "",
                        o.thesis() == null ? "(no reason given)" : o.thesis()));
            }
        }
    }

    private TradeDecision newDecision(UUID cycleId, PortfolioManagerAgent.Order o, Quote q, Double benchPrice) {
        TradeDecision d = new TradeDecision();
        d.setCycleId(cycleId);
        d.setSymbol(o.symbol());
        d.setAction(o.action());
        d.setConviction(BigDecimal.valueOf(o.conviction()).setScale(4, RoundingMode.HALF_UP));
        d.setProposedNotional(bd(o.notionalUsd()));
        d.setStopLoss(bd(o.stopLoss()));
        d.setTakeProfit(bd(o.takeProfit()));
        if (o.action().isBuy() && o.limitPrice() != null && o.limitPrice() > 0
                && (q == null || o.limitPrice() < q.price())) {
            d.setLimitPrice(BigDecimal.valueOf(o.limitPrice()));
        }
        d.setPmThesis(o.thesis());
        d.setStatus(o.action() == TradeAction.HOLD ? DecisionStatus.HOLD : DecisionStatus.PROPOSED);
        d.setPriceAtDecision(q == null ? null : BigDecimal.valueOf(q.price()));
        d.setBenchmarkPriceAtDecision(benchPrice == null ? null : BigDecimal.valueOf(benchPrice));
        d.setCreatedAt(Instant.now());
        return decisionRepository.save(d);
    }

    private static String pendingText(List<TradeDecision> resting) {
        StringBuilder sb = new StringBuilder();
        for (TradeDecision d : resting) {
            sb.append(String.format(Locale.ROOT, "- %s BUY limit %s for %s USD, stop %s, target %s (placed %s)%n",
                    d.getSymbol(), Prompts.n2(d.getLimitPrice()), Prompts.n2(d.getApprovedNotional()),
                    Prompts.n2(d.getStopLoss()), Prompts.n2(d.getTakeProfit()),
                    d.getCreatedAt().truncatedTo(ChronoUnit.MINUTES)));
        }
        return sb.toString().trim();
    }

    private void reject(TradeDecision d, String verdict, String reason) {
        d.setRiskVerdict(verdict);
        d.setRiskReason(reason);
        d.setStatus(DecisionStatus.REJECTED);
        d.setStatusReason(reason);
    }

    private RiskRules.Facts facts(Map<String, Quote> quotes, Map<String, Technicals> technicals,
                                  Map<String, Fundamentals> fundamentals, FundSnapshot fund, LocalDate today) {
        Map<String, Double> prices = new HashMap<>();
        quotes.forEach((s, q) -> prices.put(s, q.price()));
        Map<String, Double> atr = new HashMap<>();
        technicals.forEach((s, t) -> {
            if (t.atr14() != null) atr.put(s, t.atr14());
        });
        Map<String, String> sectors = new HashMap<>();
        Map<String, LocalDate> earnings = new HashMap<>();
        fundamentals.forEach((s, f) -> {
            if (f.industry() != null) sectors.put(s, f.industry());
            if (f.nextEarningsDate() != null) earnings.put(s, f.nextEarningsDate());
        });
        fund.holdings().forEach(h -> {
            if (h.sector() != null) sectors.putIfAbsent(h.symbol(), h.sector());
        });

        Instant cooldownStart = Instant.now().minus(props.getRisk().getReentryCooldownDays(), ChronoUnit.DAYS);
        Set<String> stoppedOut = new HashSet<>();
        for (Trade t : tradeRepository.findByExecutedAtAfterOrderByExecutedAtAsc(cooldownStart)) {
            if (t.getReason() == TradeReason.STOP_LOSS || t.getReason() == TradeReason.TRAILING_STOP) {
                stoppedOut.add(t.getSymbol());
            }
        }

        double todayLossPct = navRepository.findAllByOrderByAsOfDateAsc().stream()
                .filter(n -> n.getAsOfDate().isBefore(today))
                .reduce((a, b) -> b)
                .map(n -> Math.max(0, (1 - fund.equity().doubleValue() / n.getEquity().doubleValue()) * 100))
                .orElse(0.0);

        return new RiskRules.Facts(prices, atr, sectors, earnings, stoppedOut, todayLossPct, today);
    }

    // ------------------------------------------------------------------ macro

    private static final List<String> MARKET_ETFS = List.of("IWM", "XLK", "XLF", "XLE", "XLV", "XLY", "XLP", "XLI",
            "XLU", "XLB", "XLRE", "XLC", "SMH", "TLT", "GLD");

    private Map<String, SocialBuzz> socialBuzz(UUID cycleId) {
        try {
            return macro.socialBuzz();
        } catch (Exception e) {
            journal.warn(cycleId, "SOCIAL_UNAVAILABLE", null, e.getMessage());
            return Map.of();
        }
    }

    /**
     * The macro analyst's brief for this cycle. A brief written in the last 90 minutes is reused
     * (e.g. by an event cycle) instead of paying for a new one.
     */
    private String marketBrief(CycleContext ctx, String indexTable, Map<String, SocialBuzz> buzz, List<Lesson> lessons) {
        Instant recent = Instant.now().minus(90, ChronoUnit.MINUTES);
        Optional<AnalystReport> earlier = reportRepository.findFirstBySymbolAndAgentAndCreatedAtAfterOrderByCreatedAtDesc(
                MacroAnalystAgent.MARKET_SYMBOL, MacroAnalystAgent.NAME, recent);
        try {
            MacroAnalystAgent.Brief brief;
            if (earlier.isPresent() && earlier.get().getPayload() != null) {
                brief = MacroAnalystAgent.fromJson(objectMapper.readTree(earlier.get().getPayload()), earlier.get().getAgentCallId());
                saveReport(ctx, new AnalystView(MacroAnalystAgent.NAME, MacroAnalystAgent.MARKET_SYMBOL, brief.regime(),
                        regimeScore(brief.regime()), brief.confidence(), brief.summary(), brief.payload(), brief.callId()), true);
            } else {
                brief = macroAnalyst.analyze(ctx, indexTable, market.technicals(MARKET_ETFS),
                        safe(macro::indicators, List.of()), safe(() -> macro.marketNews(25), List.of()), buzz, lessons);
                saveReport(ctx, new AnalystView(MacroAnalystAgent.NAME, MacroAnalystAgent.MARKET_SYMBOL, brief.regime(),
                        regimeScore(brief.regime()), brief.confidence(), brief.summary(), brief.payload(), brief.callId()), false);
            }
            journal.info(ctx.cycleId(), "MARKET_REGIME", null, brief.regime() + " — " + (brief.summary() == null ? "" : brief.summary()));
            return brief.text();
        } catch (Exception e) {
            journal.warn(ctx.cycleId(), "MACRO_ANALYST_FAILED", null, "Continuing with index technicals only: " + e.getMessage());
            return "Macro analyst brief unavailable this cycle.";
        }
    }

    private static int regimeScore(String regime) {
        return switch (regime) {
            case "RISK_ON" -> 50;
            case "RISK_OFF" -> -50;
            default -> 0;
        };
    }

    private <T> T safe(java.util.function.Supplier<T> s, T fallback) {
        try {
            return s.get();
        } catch (Exception e) {
            log.warn("macro data unavailable: {}", e.getMessage());
            return fallback;
        }
    }

    private String regime(Map<String, Quote> quotes) {
        StringBuilder sb = new StringBuilder();
        Map<String, Technicals> idx = market.technicals(List.of(props.getBenchmark(), QQQ));
        for (String s : List.of(props.getBenchmark(), QQQ)) {
            Technicals t = idx.get(s);
            Quote q = quotes.get(s);
            sb.append(s).append(": ").append(Prompts.quote(q));
            if (t != null) {
                sb.append(String.format(Locale.ROOT,
                        "; daily trend %s, RSI %s, 20d %s%%, 60d %s%%, from 52w high %s%%, close vs EMA50 %s / EMA200 %s",
                        t.trend(), Prompts.n1(t.rsi14()), Prompts.n1(t.return20d()), Prompts.n1(t.return60d()),
                        Prompts.n1(t.pctFrom52wHigh()), Prompts.n2(t.ema50()), Prompts.n2(t.ema200())));
            }
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private void ensureBenchmarkAnchor(Quote benchmarkQuote) {
        if (benchmarkQuote == null) {
            return;
        }
        ledger.anchorBenchmark(BigDecimal.valueOf(benchmarkQuote.price()));
    }

    String limitsText() {
        FundProperties.Risk r = props.getRisk();
        FundProperties.Execution e = props.getExecution();
        return String.format(Locale.ROOT,
                "- max %d open positions, max %d new positions per cycle%n"
                        + "- max %.0f%% of equity in one position, max %.0f%% in one industry, keep at least %.0f%% cash%n"
                        + "- stop-loss required, between %.0f%% and %.0f%% below entry (code adjusts it otherwise); stops only move up%n"
                        + "- no buys within %d days before earnings; no re-entry for %d days after a stop-out%n"
                        + "- new buy sizes halve at %.0f%% fund drawdown, no new buys at %.0f%% drawdown or after a %.0f%% loss on the day%n"
                        + "- COSTS: every buy and every sell pays a flat %s USD commission, plus %d bps slippage on the price. "
                        + "A round trip therefore costs %.2f USD — on a small fund this is a large drag, so trade less and bigger.%n"
                        + "- minimum order %.0f USD (so commissions stay within %.1f%% of a position); the gain at the take-profit "
                        + "must be at least %.0fx the round-trip commission; trimming a position under %.0f USD is turned into a full sell%n"
                        + "- price at least %.0f USD; no day-trading restriction",
                r.getMaxPositions(), r.getMaxNewPositionsPerCycle(), r.getMaxPositionPct(), r.getMaxSectorPct(),
                r.getMinCashPct(), r.getMinStopPct(), r.getMaxStopPct(), r.getEarningsBlackoutDays(),
                r.getReentryCooldownDays(), r.getDrawdownReducePct(), r.getDrawdownHaltPct(), r.getDailyLossHaltPct(),
                e.getCommissionPerOrder().stripTrailingZeros().toPlainString(), e.getSlippageBps(),
                2 * e.getCommissionPerOrder().doubleValue(), RiskRules.minimumOrder(e), e.getMaxRoundTripCommissionPct(),
                e.getMinTargetToCommissionRatio(), 2 * RiskRules.minimumOrder(e), r.getMinPrice());
    }

    private String toJson(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal bd(Double v) {
        return v == null ? null : BigDecimal.valueOf(v);
    }
}
