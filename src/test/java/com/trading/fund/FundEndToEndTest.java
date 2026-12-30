package com.trading.fund;

import com.trading.fund.domain.CycleStatus;
import com.trading.fund.domain.CycleType;
import com.trading.fund.domain.DecisionStatus;
import com.trading.fund.domain.FundCycle;
import com.trading.fund.domain.FundPosition;
import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeReason;
import com.trading.fund.engine.FundLedger;
import com.trading.fund.engine.FundOrchestrator;
import com.trading.fund.repo.AgentCallRepository;
import com.trading.fund.repo.AnalystReportRepository;
import com.trading.fund.repo.CandidateRepository;
import com.trading.fund.repo.FundCycleRepository;
import com.trading.fund.repo.FundEventRepository;
import com.trading.fund.repo.FundMemoRepository;
import com.trading.fund.repo.LessonRepository;
import com.trading.fund.repo.NavSnapshotRepository;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.fund.repo.TradeRepository;
import com.trading.market.mock.SyntheticMarket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Runs the whole fund offline (mock profile: H2 + synthetic market + mock LLM): a decision cycle
 * with every agent, execution, a stop-loss exit in the risk check, the daily close and the weekly
 * review that writes lessons.
 */
@SpringBootTest
@ActiveProfiles("mock")
class FundEndToEndTest {

    @Autowired FundOrchestrator orchestrator;
    @Autowired FundLedger ledger;
    @Autowired SyntheticMarket market;
    @Autowired FundCycleRepository cycles;
    @Autowired AgentCallRepository calls;
    @Autowired AnalystReportRepository reports;
    @Autowired CandidateRepository candidates;
    @Autowired TradeDecisionRepository decisions;
    @Autowired TradeRepository trades;
    @Autowired NavSnapshotRepository navs;
    @Autowired FundMemoRepository memos;
    @Autowired LessonRepository lessons;
    @Autowired FundEventRepository events;

    @BeforeEach
    void reset() {
        market.clearOverrides();
        market.setMarketOpen(true);
        ledger.reset(new BigDecimal("1000"));
    }

    @Test
    void should_run_full_decision_cycle_with_market_and_limit_orders_and_complete_audit_trail() {
        FundOrchestrator.TickResult r = orchestrator.runNow(CycleType.DECISION, true, true);
        assertThat(r.action()).isEqualTo("STARTED");
        FundCycle cycle = cycles.findById(r.cycleId()).orElseThrow();
        assertThat(cycle.getStatus()).as(cycle.getError()).isEqualTo(CycleStatus.COMPLETED);

        // Every agent was called and logged.
        List<String> agents = calls.findByCycleIdOrderByCreatedAtAsc(cycle.getId()).stream().map(c -> c.getAgent()).toList();
        assertThat(agents).contains("MACRO_ANALYST", "SCOUT", "TECHNICAL_ANALYST", "FUNDAMENTAL_ANALYST",
                "PORTFOLIO_MANAGER", "RISK_MANAGER", "CIO");
        assertThat(reports.findByCycleIdOrderByCreatedAtAsc(cycle.getId()))
                .anySatisfy(rep -> {
                    assertThat(rep.getSymbol()).isEqualTo("MARKET");
                    assertThat(rep.getStance()).isEqualTo("RISK_ON");
                });
        assertThat(cycle.getLlmCalls()).isEqualTo(agents.size());
        assertThat(candidates.findAll()).isNotEmpty();
        assertThat(reports.findByCycleIdOrderByCreatedAtAsc(cycle.getId())).isNotEmpty();

        // PM: one market buy (filled) and one limit buy below the market (resting).
        var ds = decisions.findByCycleIdOrderByCreatedAtAsc(cycle.getId());
        assertThat(ds).allSatisfy(d -> {
            assertThat(d.getRiskVerdict()).isEqualTo("APPROVE");
            assertThat(d.getCioVerdict()).isEqualTo("APPROVE");
        });
        assertThat(ds).filteredOn(d -> d.getStatus() == DecisionStatus.EXECUTED).hasSize(1)
                .allSatisfy(d -> assertThat(d.getTradeId()).isNotNull());
        assertThat(ds).filteredOn(d -> d.getStatus() == DecisionStatus.PENDING).hasSize(1)
                .allSatisfy(d -> {
                    assertThat(d.getLimitPrice()).isLessThan(d.getPriceAtDecision());
                    assertThat(d.getExpiresAt()).isNotNull();
                });
        List<FundPosition> positions = ledger.positions();
        assertThat(positions).hasSize(1);
        assertThat(positions.get(0).getStopLoss()).isLessThan(positions.get(0).getAvgCost());
        assertThat(positions.get(0).getTakeProfit()).isGreaterThan(positions.get(0).getAvgCost());
        // 150 USD spent plus a 1.5 USD commission; slippage is in the fill price, the commission in the cost basis.
        assertThat(ledger.account().getCash().doubleValue()).isCloseTo(848.50, org.assertj.core.data.Offset.offset(0.01));
        Trade buy = trades.findByCycleIdOrderByExecutedAtAsc(cycle.getId()).get(0);
        assertThat(buy.getCommission()).isEqualByComparingTo("1.5");
        assertThat(positions.get(0).getAvgCost().multiply(positions.get(0).getQuantity()).doubleValue())
                .isCloseTo(151.5, org.assertj.core.data.Offset.offset(0.05));
        assertThat(memos.findByCycleId(cycle.getId())).hasSize(1);
        assertThat(ledger.account().getBenchmarkStartPrice()).isNotNull();
    }

    /** Runs a decision cycle and fills its resting limit order, leaving two positions. */
    private List<FundPosition> twoPositions() {
        orchestrator.runNow(CycleType.DECISION, true, true);
        var pending = decisions.findByStatusOrderByCreatedAtAsc(DecisionStatus.PENDING);
        assertThat(pending).hasSize(1);
        market.overridePrice(pending.get(0).getSymbol(), pending.get(0).getLimitPrice().doubleValue() * 0.995);
        FundOrchestrator.TickResult r = orchestrator.runNow(CycleType.RISK_CHECK, false, true);
        assertThat(trades.findByCycleIdOrderByExecutedAtAsc(r.cycleId())).hasSize(1);
        assertThat(decisions.findById(pending.get(0).getId()).orElseThrow().getStatus()).isEqualTo(DecisionStatus.EXECUTED);
        market.clearOverrides();
        List<FundPosition> positions = ledger.positions();
        assertThat(positions).hasSize(2);
        return positions;
    }

    @Test
    void should_fill_resting_limit_order_when_price_reaches_it() {
        twoPositions();
    }

    @Test
    void should_exit_on_stop_loss_and_take_profit_net_of_commission_during_risk_check() {
        List<FundPosition> positions = twoPositions();
        FundPosition loser = positions.get(0);
        FundPosition winner = positions.get(1);
        market.overridePrice(loser.getSymbol(), loser.getStopLoss().doubleValue() * 0.99);
        market.overridePrice(winner.getSymbol(), winner.getTakeProfit().doubleValue() * 1.01);

        FundOrchestrator.TickResult r = orchestrator.runNow(CycleType.RISK_CHECK, false, true);
        assertThat(cycles.findById(r.cycleId()).orElseThrow().getStatus()).isEqualTo(CycleStatus.COMPLETED);

        List<Trade> exits = trades.findByCycleIdOrderByExecutedAtAsc(r.cycleId());
        assertThat(exits).extracting(Trade::getReason).containsExactlyInAnyOrder(TradeReason.STOP_LOSS, TradeReason.TAKE_PROFIT);
        assertThat(exits).filteredOn(t -> t.getReason() == TradeReason.STOP_LOSS)
                .allSatisfy(t -> assertThat(t.getRealizedPnl()).isNegative());
        assertThat(exits).filteredOn(t -> t.getReason() == TradeReason.TAKE_PROFIT)
                .allSatisfy(t -> assertThat(t.getRealizedPnl()).isPositive());
        assertThat(exits).allSatisfy(t -> assertThat(t.getCommission()).isEqualByComparingTo("1.5"));
        // ~150 USD positions are too small to sell half after commissions: the target closes the whole position.
        assertThat(ledger.positions()).isEmpty();
        // Cash = start - 4 commissions + realized P/L (which is already net of commissions on both sides).
        BigDecimal realized = trades.totalRealizedPnl();
        assertThat(ledger.account().getCash().doubleValue())
                .isCloseTo(1000 + realized.doubleValue(), org.assertj.core.data.Offset.offset(0.05));
    }

    @Test
    void should_skip_execution_when_market_closed() {
        market.setMarketOpen(false);
        // mock profile keeps require-market-open=true
        FundOrchestrator.TickResult r = orchestrator.runNow(CycleType.DECISION, true, true);
        assertThat(decisions.findByCycleIdOrderByCreatedAtAsc(r.cycleId()))
                .filteredOn(d -> d.getAction().isBuy())
                .allSatisfy(d -> assertThat(d.getStatus()).isEqualTo(DecisionStatus.SKIPPED));
        assertThat(ledger.positions()).isEmpty();
    }

    @Test
    void should_close_the_day_and_learn_in_weekly_review() {
        orchestrator.runNow(CycleType.DECISION, true, true);
        // Nothing has played out yet: the review must not invent lessons.
        orchestrator.runNow(CycleType.WEEKLY_REVIEW, false, true);
        assertThat(lessons.findAll()).isEmpty();

        // Close half of the position at its target so there is a measured outcome to learn from.
        FundPosition held = ledger.positions().get(0);
        market.overridePrice(held.getSymbol(), held.getTakeProfit().doubleValue() * 1.01);
        orchestrator.runNow(CycleType.RISK_CHECK, false, true);
        market.clearOverrides();

        FundOrchestrator.TickResult close = orchestrator.runNow(CycleType.DAILY_CLOSE, false, true);
        assertThat(cycles.findById(close.cycleId()).orElseThrow().getStatus()).isEqualTo(CycleStatus.COMPLETED);
        assertThat(navs.findAll()).hasSize(1);
        assertThat(navs.findAll().get(0).getBenchmarkEquity()).isNotNull();
        assertThat(memos.findByKindOrderByCreatedAtDesc("DAILY", org.springframework.data.domain.PageRequest.of(0, 5))).hasSize(1);

        FundOrchestrator.TickResult weekly = orchestrator.runNow(CycleType.WEEKLY_REVIEW, false, true);
        assertThat(cycles.findById(weekly.cycleId()).orElseThrow().getStatus()).isEqualTo(CycleStatus.COMPLETED);
        assertThat(lessons.findByActiveTrueOrderByCreatedAtDesc()).hasSize(1);

        // The next decision cycle shows the lesson to the agents.
        FundOrchestrator.TickResult next = orchestrator.runNow(CycleType.DECISION, false, true);
        UUID id = next.cycleId();
        assertThat(calls.findByCycleIdOrderByCreatedAtAsc(id)).filteredOn(c -> c.getAgent().equals("PORTFOLIO_MANAGER"))
                .allSatisfy(c -> assertThat(c.getUserPrompt()).contains("Do not chase names"));
        // The old resting limit order was replaced by this cycle.
        assertThat(decisions.findAll()).filteredOn(d -> d.getStatus() == DecisionStatus.CANCELLED).hasSize(1);
    }

    @Test
    void should_answer_tick_without_error() {
        FundOrchestrator.TickResult r = orchestrator.tick("TEST");
        assertThat(r.action()).isIn("STARTED", "IDLE", "BUSY");
        for (int i = 0; i < 300 && orchestrator.isBusy(); i++) {
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        assertThat(orchestrator.isBusy()).isFalse();
    }

    @Test
    void should_plan_a_sale_before_the_open_and_fill_it_at_the_first_session_price() {
        twoPositions();
        market.setMarketOpen(false);
        FundOrchestrator.TickResult pre = orchestrator.runNow(CycleType.PRE_OPEN, false, true);
        FundCycle cycle = cycles.findById(pre.cycleId()).orElseThrow();
        assertThat(cycle.getStatus()).as(cycle.getError()).isEqualTo(CycleStatus.COMPLETED);
        assertThat(calls.findByCycleIdOrderByCreatedAtAsc(cycle.getId())).extracting(c -> c.getAgent()).containsExactly("PRE_OPEN");
        assertThat(trades.findByCycleIdOrderByExecutedAtAsc(cycle.getId())).as("the pre-open check never trades").isEmpty();
        assertThat(ledger.positions()).hasSize(2);
        var planned = decisions.findByStatusOrderByCreatedAtAsc(DecisionStatus.PENDING);
        assertThat(planned).singleElement().satisfies(d -> {
            assertThat(d.getAction().isSell()).isTrue();
            assertThat(d.getSellFraction()).isEqualByComparingTo("1");
            assertThat(d.getPriceAtDecision()).isNotNull();
            assertThat(d.getExpiresAt()).isNotNull();
            assertThat(d.getPmThesis()).startsWith("Pre-open check:");
        });
        assertThat(events.findByCycleIdOrderByCreatedAtAsc(cycle.getId())).extracting(e -> e.getEventType())
                .contains("PRE_OPEN_SUMMARY", "PRE_OPEN_SALE_PLANNED", "PRE_OPEN_HOLD");

        market.setMarketOpen(true);
        FundOrchestrator.TickResult risk = orchestrator.runNow(CycleType.RISK_CHECK, false, true);
        assertThat(trades.findByCycleIdOrderByExecutedAtAsc(risk.cycleId())).singleElement()
                .satisfies(t -> {
                    assertThat(t.getReason()).isEqualTo(TradeReason.PRE_OPEN_PLAN);
                    assertThat(t.getSymbol()).isEqualTo(planned.get(0).getSymbol());
                });
        assertThat(decisions.findById(planned.get(0).getId()).orElseThrow().getStatus()).isEqualTo(DecisionStatus.EXECUTED);
        assertThat(ledger.positions()).hasSize(1);
    }

    @Test
    void should_make_and_journal_an_explicit_decision_for_a_holding_that_reports_before_the_next_session() {
        orchestrator.runNow(CycleType.DECISION, true, true);
        String held = ledger.positions().get(0).getSymbol();
        market.overrideEarnings(held, LocalDate.now(ZoneId.of("America/New_York")));

        FundOrchestrator.TickResult r = orchestrator.runNow(CycleType.DECISION, false, true);
        assertThat(cycles.findById(r.cycleId()).orElseThrow().getStatus()).isEqualTo(CycleStatus.COMPLETED);
        assertThat(calls.findByCycleIdOrderByCreatedAtAsc(r.cycleId()))
                .filteredOn(c -> c.getAgent().equals("PORTFOLIO_MANAGER")).singleElement()
                .satisfies(c -> assertThat(c.getUserPrompt()).contains("EARNINGS DECISION REQUIRED"));
        assertThat(events.findByCycleIdOrderByCreatedAtAsc(r.cycleId()))
                .filteredOn(e -> e.getEventType().equals("EARNINGS_DECISION")).singleElement()
                .satisfies(e -> {
                    assertThat(e.getSymbol()).isEqualTo(held);
                    assertThat(e.getMessage()).contains("after the close").contains("HOLD");
                });
    }
}
