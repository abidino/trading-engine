package com.trading.fund.engine;

import com.trading.fund.agent.ChiefInvestmentOfficerAgent;
import com.trading.fund.agent.CycleContext;
import com.trading.fund.agent.Prompts;
import com.trading.fund.domain.FundMemo;
import com.trading.fund.domain.Lesson;
import com.trading.fund.domain.NavSnapshot;
import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeDecision;
import com.trading.fund.repo.FundMemoRepository;
import com.trading.fund.repo.LessonRepository;
import com.trading.fund.repo.NavSnapshotRepository;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.fund.repo.TradeRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Weekly post-mortem: the CIO reads every scored decision, every trade and the equity curve,
 * then adds and retires lessons. Active lessons are injected into every agent prompt, which is how
 * the fund learns from its own mistakes.
 */
@Slf4j
@Service
public class WeeklyReviewRunner {

    private final FundProperties props;
    private final FundLedger ledger;
    private final TradeDecisionRepository decisionRepository;
    private final TradeRepository tradeRepository;
    private final NavSnapshotRepository navRepository;
    private final LessonRepository lessonRepository;
    private final FundMemoRepository memoRepository;
    private final ChiefInvestmentOfficerAgent cio;
    private final Journal journal;

    public WeeklyReviewRunner(FundProperties props, FundLedger ledger, TradeDecisionRepository decisionRepository,
                              TradeRepository tradeRepository, NavSnapshotRepository navRepository,
                              LessonRepository lessonRepository, FundMemoRepository memoRepository,
                              ChiefInvestmentOfficerAgent cio, Journal journal) {
        this.props = props;
        this.ledger = ledger;
        this.decisionRepository = decisionRepository;
        this.tradeRepository = tradeRepository;
        this.navRepository = navRepository;
        this.lessonRepository = lessonRepository;
        this.memoRepository = memoRepository;
        this.cio = cio;
        this.journal = journal;
    }

    public String run(CycleContext ctx) {
        Instant since = Instant.now().minus(21, ChronoUnit.DAYS);
        List<TradeDecision> decisions = decisionRepository.findByCreatedAtAfterOrderByCreatedAtAsc(since);
        List<Trade> trades = tradeRepository.findByExecutedAtAfterOrderByExecutedAtAsc(since);
        boolean anyScored = decisions.stream().anyMatch(d -> d.getEvaluatedAt() != null);
        boolean anyClosed = trades.stream().anyMatch(t -> t.getRealizedPnl() != null);
        if (!anyScored && !anyClosed) {
            // Lessons must come from measured outcomes, not from proposals that have not played out yet.
            journal.info(ctx.cycleId(), "WEEKLY_REVIEW_SKIPPED", null,
                    "No scored decisions and no closed trades yet — no evidence to learn from.");
            return "No scored decisions or closed trades in the review window; nothing to learn from yet.";
        }
        List<Lesson> active = lessonRepository.findByActiveTrueOrderByCreatedAtDesc();
        String report = report(decisions, trades, active);

        ChiefInvestmentOfficerAgent.Review review = cio.weeklyReview(ctx, report, props.getAnalysis().getMaxActiveLessons());

        int retired = 0;
        for (String id : review.retireLessonIds()) {
            try {
                UUID uuid = UUID.fromString(id.trim());
                for (Lesson l : active) {
                    if (l.getId().equals(uuid) && l.isActive()) {
                        l.setActive(false);
                        lessonRepository.save(l);
                        retired++;
                    }
                }
            } catch (IllegalArgumentException ignored) {
                // the model returned something that is not one of our ids
            }
        }
        for (ChiefInvestmentOfficerAgent.NewLesson nl : review.lessons()) {
            Lesson l = new Lesson();
            l.setBody(nl.body());
            l.setCategory(nl.category());
            l.setActive(true);
            l.setSourceCycleId(ctx.cycleId());
            l.setCreatedAt(Instant.now());
            lessonRepository.save(l);
        }
        List<Lesson> nowActive = lessonRepository.findByActiveTrueOrderByCreatedAtDesc();
        for (int i = props.getAnalysis().getMaxActiveLessons(); i < nowActive.size(); i++) {
            nowActive.get(i).setActive(false);
            lessonRepository.save(nowActive.get(i));
            retired++;
        }

        FundMemo memo = new FundMemo();
        memo.setCycleId(ctx.cycleId());
        memo.setKind("WEEKLY");
        memo.setTitle("Weekly review " + java.time.LocalDate.now());
        memo.setBody(review.assessment() == null ? "" : review.assessment());
        memo.setCreatedAt(Instant.now());
        memoRepository.save(memo);
        journal.info(ctx.cycleId(), "LESSONS_UPDATED", null,
                review.lessons().size() + " lessons added, " + retired + " retired");
        return String.format(Locale.ROOT, "Reviewed %d decisions and %d trades; %d lessons added, %d retired.",
                decisions.size(), trades.size(), review.lessons().size(), retired);
    }

    private String report(List<TradeDecision> decisions, List<Trade> trades, List<Lesson> active) {
        FundSnapshot fund = ledger.snapshot();
        StringBuilder sb = new StringBuilder();
        sb.append("## Fund now\n").append(Prompts.fund(fund)).append("\n\n");
        sb.append("## Equity curve (date: fund equity | benchmark-equivalent equity)\n");
        for (NavSnapshot n : navRepository.findAllByOrderByAsOfDateAsc()) {
            sb.append(String.format(Locale.ROOT, "%s: %s | %s%n", n.getAsOfDate(), n.getEquity(),
                    n.getBenchmarkEquity() == null ? "-" : n.getBenchmarkEquity()));
        }
        sb.append("\n## Decisions of the last 3 weeks\n");
        sb.append("Outcome columns: return = symbol move since the decision; excess = that move minus the benchmark's move, ")
                .append("both in %, measured ").append(props.getAnalysis().getEvaluationHorizonDays())
                .append(" days later. For BUY/ADD/HOLD a positive excess is good; for SELL/TRIM a negative one is good. ")
                .append("Unscored decisions are too recent.\n");
        for (TradeDecision d : decisions) {
            sb.append(String.format(Locale.ROOT,
                    "- %s %s %s status=%s conviction=%s price=%s stop=%s target=%s return=%s excess=%s%n"
                            + "  thesis: %s%n  rules: %s | risk: %s %s | cio: %s%n",
                    d.getCreatedAt().truncatedTo(ChronoUnit.MINUTES), d.getAction(), d.getSymbol(), d.getStatus(),
                    Prompts.n2(d.getConviction()), Prompts.n2(d.getPriceAtDecision()), Prompts.n2(d.getStopLoss()),
                    Prompts.n2(d.getTakeProfit()), Prompts.n2(d.getEvalReturnPct()), Prompts.n2(d.getEvalExcessPct()),
                    Prompts.truncate(d.getPmThesis(), 300),
                    d.getRuleNotes() == null || d.getRuleNotes().isBlank() ? "-" : Prompts.truncate(d.getRuleNotes(), 200),
                    d.getRiskVerdict() == null ? "-" : d.getRiskVerdict(),
                    d.getRiskReason() == null ? "" : Prompts.truncate(d.getRiskReason(), 160),
                    d.getCioVerdict() == null ? "-" : d.getCioVerdict()));
        }
        sb.append("\n## Trades of the last 3 weeks\n");
        for (Trade t : trades) {
            sb.append(String.format(Locale.ROOT, "- %s %s %s %s @ %s (%s)%s%n",
                    t.getExecutedAt().truncatedTo(ChronoUnit.MINUTES), t.getSide(), t.getSymbol(),
                    t.getQuantity().stripTrailingZeros().toPlainString(), Prompts.n2(t.getPrice()), t.getReason(),
                    t.getRealizedPnl() == null ? "" : " realized P/L " + t.getRealizedPnl()));
        }
        sb.append("\n## Lessons currently in force (id: lesson)\n");
        if (active.isEmpty()) {
            sb.append("None yet.\n");
        }
        for (Lesson l : active) {
            sb.append(l.getId()).append(": [").append(l.getCategory()).append("] ").append(l.getBody()).append('\n');
        }
        return sb.toString();
    }
}
