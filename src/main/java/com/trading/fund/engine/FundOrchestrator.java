package com.trading.fund.engine;

import com.trading.fund.agent.CycleContext;
import com.trading.fund.domain.CycleStatus;
import com.trading.fund.domain.CycleType;
import com.trading.fund.domain.FundCycle;
import com.trading.fund.repo.FundCycleRepository;
import com.trading.market.model.MarketClock;
import com.trading.market.model.TradingDay;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The fund's heartbeat. {@link #tick(String)} asks {@link SchedulePlanner} what is due and starts it.
 * Ticks come from the internal scheduler and from outside (a GitHub Actions cron hitting
 * {@code POST /api/v1/fund/tick}) — the latter also wakes a sleeping free-tier App Service.
 *
 * <p>Only one cycle runs at a time (single worker thread + busy flag). Scheduled cycles carry a
 * unique slot key in the database, so the same slot never runs twice even if two ticks race or the
 * app restarts. All state lives in the database; nothing important is held in memory.</p>
 */
@Slf4j
@Service
public class FundOrchestrator {

    private final FundProperties props;
    private final MarketService market;
    private final FundCycleRepository cycleRepository;
    private final FundLedger ledger;
    private final DecisionCycleRunner decisionRunner;
    private final RiskCheckRunner riskRunner;
    private final DailyCloseRunner dailyCloseRunner;
    private final WeeklyReviewRunner weeklyRunner;
    private final PreOpenRunner preOpenRunner;
    private final Journal journal;
    private final ZoneId zone;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "fund-cycle");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean busy = new AtomicBoolean(false);
    private volatile TradingDay cachedDay;
    private volatile LocalDate cachedDayDate;

    public FundOrchestrator(FundProperties props, MarketService market, FundCycleRepository cycleRepository,
                            FundLedger ledger, DecisionCycleRunner decisionRunner, RiskCheckRunner riskRunner,
                            DailyCloseRunner dailyCloseRunner, WeeklyReviewRunner weeklyRunner,
                            PreOpenRunner preOpenRunner, Journal journal) {
        this.props = props;
        this.market = market;
        this.cycleRepository = cycleRepository;
        this.ledger = ledger;
        this.decisionRunner = decisionRunner;
        this.riskRunner = riskRunner;
        this.dailyCloseRunner = dailyCloseRunner;
        this.weeklyRunner = weeklyRunner;
        this.preOpenRunner = preOpenRunner;
        this.journal = journal;
        this.zone = ZoneId.of(props.getTimezone());
    }

    public record TickResult(String action, String detail, UUID cycleId) {
    }

    // ------------------------------------------------------------------ lifecycle

    @EventListener(ApplicationReadyEvent.class)
    public void onReady() {
        ledger.account();
        for (FundCycle c : cycleRepository.findByStatus(CycleStatus.RUNNING)) {
            c.setStatus(CycleStatus.FAILED);
            c.setError("Interrupted: the application restarted while this cycle was running.");
            c.setFinishedAt(Instant.now());
            cycleRepository.save(c);
            log.warn("Marked interrupted cycle {} ({}) as FAILED", c.getId(), c.getType());
        }
    }

    @Scheduled(fixedDelayString = "${fund.scheduler.internal-interval-ms:300000}", initialDelay = 60_000)
    public void internalTick() {
        if (props.getScheduler().isInternalEnabled()) {
            TickResult r = tick("INTERNAL");
            log.debug("internal tick: {} {}", r.action(), r.detail());
        }
    }

    public boolean isBusy() {
        return busy.get();
    }

    // ------------------------------------------------------------------ tick

    public synchronized TickResult tick(String trigger) {
        if (busy.get()) {
            return new TickResult("BUSY", "A cycle is already running", null);
        }
        ZonedDateTime now = ZonedDateTime.now(zone);
        MarketClock clock;
        TradingDay today;
        try {
            clock = market.clock();
            today = tradingDay(now.toLocalDate());
        } catch (Exception e) {
            log.warn("tick: market clock unavailable: {}", e.getMessage());
            return new TickResult("ERROR", "Market clock unavailable: " + e.getMessage(), null);
        }
        Set<String> done = doneKeys(now);
        Instant lastRisk = cycleRepository.findFirstByTypeOrderByStartedAtDesc(CycleType.RISK_CHECK)
                .map(FundCycle::getStartedAt).orElse(null);
        Optional<FundCycle> lastWeekly = cycleRepository.findFirstByTypeAndStatusOrderByStartedAtDesc(
                CycleType.WEEKLY_REVIEW, CycleStatus.COMPLETED);
        Optional<FundCycle> lastClose = cycleRepository.findFirstByTypeAndStatusOrderByStartedAtDesc(
                CycleType.DAILY_CLOSE, CycleStatus.COMPLETED);
        boolean closeSinceWeekly = lastClose.isPresent()
                && (lastWeekly.isEmpty() || lastClose.get().getStartedAt().isAfter(lastWeekly.get().getStartedAt()));

        Optional<SchedulePlanner.Plan> plan = SchedulePlanner.next(new SchedulePlanner.State(
                now, today, clock.open(), done, lastRisk, closeSinceWeekly), props.getScheduler());
        if (plan.isEmpty()) {
            return new TickResult("IDLE", clock.open() ? "Nothing due" : "Market closed; nothing due", null);
        }
        SchedulePlanner.Plan p = plan.get();
        return start(p.type(), p.slotKey(), trigger,
                new DecisionCycleRunner.Options(p.label(), p.scout(), false), false);
    }

    /** Runs a cycle now, outside the schedule. {@code wait} blocks until it finishes. */
    public TickResult runNow(CycleType type, boolean forceScout, boolean wait) {
        String label = ZonedDateTime.now(zone).toLocalDateTime().truncatedTo(ChronoUnit.MINUTES)
                + " ET manual " + type.name().toLowerCase().replace('_', ' ');
        return start(type, null, "MANUAL", new DecisionCycleRunner.Options(label, forceScout, false), wait);
    }

    private synchronized TickResult start(CycleType type, String slotKey, String trigger,
                                          DecisionCycleRunner.Options options, boolean wait) {
        if (!busy.compareAndSet(false, true)) {
            return new TickResult("BUSY", "A cycle is already running", null);
        }
        FundCycle cycle;
        try {
            cycle = new FundCycle();
            cycle.setType(type);
            cycle.setSlotKey(slotKey);
            cycle.setTriggerSource(trigger);
            cycle.setStatus(CycleStatus.RUNNING);
            cycle.setStartedAt(Instant.now());
            cycle = cycleRepository.saveAndFlush(cycle);
        } catch (DataIntegrityViolationException e) {
            busy.set(false);
            return new TickResult("DUPLICATE", "Slot " + slotKey + " already ran", null);
        } catch (RuntimeException e) {
            busy.set(false);
            throw e;
        }
        UUID id = cycle.getId();
        Future<?> f = worker.submit(() -> execute(id, type, options));
        if (wait) {
            try {
                f.get();
            } catch (Exception e) {
                log.warn("cycle {} wait failed: {}", id, e.getMessage());
            }
        }
        return new TickResult("STARTED", type + (slotKey == null ? "" : " " + slotKey), id);
    }

    private void execute(UUID cycleId, CycleType type, DecisionCycleRunner.Options options) {
        try {
            RiskCheckRunner.Result riskResult = runOne(cycleId, type, options);
            if (riskResult != null && !riskResult.bigMovers().isEmpty()) {
                maybeEventCycle(riskResult.bigMovers());
            }
        } finally {
            busy.set(false);
        }
    }

    /** Runs one cycle and finalises its row; returns the risk-check result for RISK_CHECK cycles. */
    private RiskCheckRunner.Result runOne(UUID cycleId, CycleType type, DecisionCycleRunner.Options options) {
        CycleContext ctx = new CycleContext(cycleId, type);
        FundCycle cycle = cycleRepository.findById(cycleId).orElseThrow();
        RiskCheckRunner.Result riskResult = null;
        log.info("Cycle {} {} started ({})", type, cycleId, options.label());
        try {
            String summary = switch (type) {
                case PRE_OPEN -> preOpenRunner.run(ctx);
                case DECISION -> decisionRunner.run(ctx, options);
                case RISK_CHECK -> {
                    riskResult = riskRunner.run(ctx);
                    yield riskResult.summary();
                }
                case DAILY_CLOSE -> dailyCloseRunner.run(ctx);
                case WEEKLY_REVIEW -> weeklyRunner.run(ctx);
            };
            cycle.setStatus(CycleStatus.COMPLETED);
            cycle.setSummary(summary);
            log.info("Cycle {} {} completed: {}", type, cycleId, summary);
        } catch (Exception e) {
            cycle.setStatus(CycleStatus.FAILED);
            cycle.setError(e.getClass().getSimpleName() + ": " + e.getMessage());
            journal.error(cycleId, "CYCLE_FAILED", null, type + " failed: " + e.getMessage());
            log.error("Cycle {} {} failed", type, cycleId, e);
        } finally {
            cycle.setFinishedAt(Instant.now());
            cycle.setLlmCalls(ctx.llmCalls());
            cycle.setPromptTokens(ctx.promptTokens());
            cycle.setCompletionTokens(ctx.completionTokens());
            cycle.setCostUsd(BigDecimal.valueOf(ctx.costUsd()).setScale(6, RoundingMode.HALF_UP));
            cycleRepository.save(cycle);
        }
        return riskResult;
    }

    /** A held name moved a lot: re-run the decision chain on the holdings, a limited number of times per day. */
    private void maybeEventCycle(List<String> movers) {
        Instant startOfDay = LocalDate.now(zone).atStartOfDay(zone).toInstant();
        long eventsToday = cycleRepository.countByTypeAndTriggerSourceAndStartedAtAfter(CycleType.DECISION, "EVENT", startOfDay);
        if (eventsToday >= props.getAnalysis().getMaxEventCyclesPerDay()) {
            return;
        }
        boolean recentDecision = cycleRepository.findFirstByTypeOrderByStartedAtDesc(CycleType.DECISION)
                .map(c -> c.getStartedAt().isAfter(Instant.now().minus(45, ChronoUnit.MINUTES))).orElse(false);
        if (recentDecision) {
            return;
        }
        FundCycle cycle = new FundCycle();
        cycle.setType(CycleType.DECISION);
        cycle.setTriggerSource("EVENT");
        cycle.setStatus(CycleStatus.RUNNING);
        cycle.setStartedAt(Instant.now());
        cycle = cycleRepository.save(cycle);
        journal.info(cycle.getId(), "EVENT_CYCLE", null, "Big intraday move in " + movers + " — re-evaluating holdings");
        runOne(cycle.getId(), CycleType.DECISION, new DecisionCycleRunner.Options(
                ZonedDateTime.now(zone).toLocalTime().truncatedTo(ChronoUnit.MINUTES)
                        + " ET event cycle (big move in " + String.join(", ", movers) + ")", false, true));
    }

    // ------------------------------------------------------------------ helpers

    private TradingDay tradingDay(LocalDate date) {
        if (date.equals(cachedDayDate)) {
            return cachedDay;
        }
        List<TradingDay> days = market.calendar(date, date);
        TradingDay day = days.stream().filter(d -> d.date().equals(date)).findFirst().orElse(null);
        cachedDay = day;
        cachedDayDate = date;
        return day;
    }

    private Set<String> doneKeys(ZonedDateTime now) {
        Set<String> keys = new HashSet<>();
        Instant since = now.minusDays(8).toInstant();
        for (FundCycle c : cycleRepository.findAllByOrderByStartedAtDesc(PageRequest.of(0, 400))) {
            if (c.getStartedAt().isBefore(since)) {
                break;
            }
            if (c.getSlotKey() != null) {
                keys.add(c.getSlotKey());
            }
        }
        return keys;
    }
}
