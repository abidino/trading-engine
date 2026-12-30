package com.trading.fund.engine;

import com.trading.fund.agent.CycleContext;
import com.trading.fund.domain.DecisionStatus;
import com.trading.fund.domain.FundPosition;
import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeAction;
import com.trading.fund.domain.TradeDecision;
import com.trading.fund.domain.TradeReason;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.market.model.MarketClock;
import com.trading.market.model.Quote;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Rule-based position protection between decision cycles — no LLM involved:
 * <ul>
 *   <li>sales planned by the pre-open check fill first, at the first regular-session price;</li>
 *   <li>price at or below the stop: close the position (STOP_LOSS, or TRAILING_STOP when the stop
 *       had been raised above the entry price);</li>
 *   <li>first take-profit hit: sell half, move the stop to break-even;</li>
 *   <li>after a gain of one ATR: trail the stop at {@code trailing-atr-multiple} x ATR below price;</li>
 *   <li>a big intraday move on a held name is reported so the orchestrator can call an extra
 *       decision cycle for the holdings.</li>
 * </ul>
 */
@Slf4j
@Service
public class RiskCheckRunner {

    private final FundProperties props;
    private final MarketService market;
    private final FundLedger ledger;
    private final PaperBroker broker;
    private final Journal journal;
    private final TradeDecisionRepository decisionRepository;
    private final PlannedSales plannedSales;

    public RiskCheckRunner(FundProperties props, MarketService market, FundLedger ledger, PaperBroker broker,
                           Journal journal, TradeDecisionRepository decisionRepository, PlannedSales plannedSales) {
        this.props = props;
        this.market = market;
        this.ledger = ledger;
        this.broker = broker;
        this.journal = journal;
        this.decisionRepository = decisionRepository;
        this.plannedSales = plannedSales;
    }

    public record Result(String summary, List<String> bigMovers) {
    }

    public Result run(CycleContext ctx) {
        int plannedFills = plannedSales.execute(ctx.cycleId());
        List<FundPosition> positions = ledger.positions();
        List<TradeDecision> pending = decisionRepository.findByStatusOrderByCreatedAtAsc(DecisionStatus.PENDING).stream()
                .filter(d -> d.getAction().isBuy()).toList();
        if (positions.isEmpty() && pending.isEmpty()) {
            return new Result(plannedFills > 0
                    ? "Planned sales filled at the open: " + plannedFills + ". No open positions left."
                    : "No open positions and no resting orders.", List.of());
        }
        MarketClock clock = market.clock();
        boolean canExecute = clock.open() || !props.getExecution().isRequireMarketOpen();
        boolean enforceSession = props.getExecution().isRequireMarketOpen();
        Set<String> symbols = new LinkedHashSet<>();
        positions.forEach(p -> symbols.add(p.getSymbol()));
        pending.forEach(d -> symbols.add(d.getSymbol()));
        Map<String, Quote> quotes = market.quotes(symbols);
        FundSnapshot fund = ledger.markToMarket(quotes);
        int limitFills = processLimitOrders(ctx, pending, quotes, canExecute);
        if (limitFills > 0) {
            positions = ledger.positions();
        }

        int exits = 0;
        int trims = 0;
        int trailed = 0;
        List<String> bigMovers = new ArrayList<>();
        List<String> stale = new ArrayList<>();
        for (FundPosition p : positions) {
            Quote q = quotes.get(p.getSymbol());
            if (q == null) {
                journal.warn(ctx.cycleId(), "NO_QUOTE", p.getSymbol(), "No live quote during risk check");
                continue;
            }
            double price = q.price();
            if (Math.abs(q.changePct()) >= props.getAnalysis().getEventMovePct()) {
                bigMovers.add(p.getSymbol());
            }
            if (!canExecute) {
                continue;
            }
            if (enforceSession && !market.regularSessionQuote(q)) {
                // Last print is from before today's open (pre-market or yesterday): wait for a real session price.
                stale.add(p.getSymbol());
                continue;
            }
            BigDecimal stop = p.getStopLoss();
            if (stop != null && price <= stop.doubleValue()) {
                TradeReason reason = stop.compareTo(p.getAvgCost()) >= 0 ? TradeReason.TRAILING_STOP : TradeReason.STOP_LOSS;
                try {
                    var t = broker.sell(p.getSymbol(), 1.0, price, reason, null, ctx.cycleId());
                    double gap = (price / stop.doubleValue() - 1) * 100;
                    journal.info(ctx.cycleId(), reason.name(), p.getSymbol(), String.format(Locale.ROOT,
                            "Price %.2f hit stop %.2f%s — closed %s shares, realized P/L %s",
                            price, stop.doubleValue(), gap < -0.5 ? String.format(Locale.ROOT, " (gapped %.1f%% through it)", gap) : "",
                            t.getQuantity().stripTrailingZeros().toPlainString(), t.getRealizedPnl()));
                    exits++;
                } catch (Exception e) {
                    journal.error(ctx.cycleId(), "STOP_EXECUTION_FAILED", p.getSymbol(), e.getMessage());
                }
                continue;
            }
            BigDecimal target = p.getTakeProfit();
            boolean tooSmallToSplit = p.getQuantity().doubleValue() * price < 2 * RiskRules.minimumOrder(props.getExecution());
            if (target != null && !p.isScaledOut() && price >= target.doubleValue() && tooSmallToSplit) {
                // Selling half of a small position would pay a full commission for a tiny sale: take it all.
                try {
                    var t = broker.sell(p.getSymbol(), 1.0, price, TradeReason.TAKE_PROFIT, null, ctx.cycleId());
                    journal.info(ctx.cycleId(), "TAKE_PROFIT", p.getSymbol(), String.format(Locale.ROOT,
                            "Price %.2f reached target %.2f — closed the whole position (too small to split after commissions), P/L %s",
                            price, target.doubleValue(), t.getRealizedPnl()));
                    exits++;
                } catch (Exception e) {
                    journal.error(ctx.cycleId(), "TAKE_PROFIT_FAILED", p.getSymbol(), e.getMessage());
                }
                continue;
            }
            if (target != null && !p.isScaledOut() && price >= target.doubleValue()) {
                try {
                    var t = broker.sell(p.getSymbol(), 0.5, price, TradeReason.TAKE_PROFIT, null, ctx.cycleId());
                    BigDecimal breakEven = p.getAvgCost();
                    BigDecimal newStop = stop == null ? breakEven : stop.max(breakEven);
                    broker.updateStops(p.getSymbol(), newStop, null, true);
                    journal.info(ctx.cycleId(), "TAKE_PROFIT", p.getSymbol(), String.format(Locale.ROOT,
                            "Price %.2f reached target %.2f — sold half (%s shares, P/L %s), stop moved to %.2f",
                            price, target.doubleValue(), t.getQuantity().stripTrailingZeros().toPlainString(),
                            t.getRealizedPnl(), newStop.doubleValue()));
                    trims++;
                } catch (Exception e) {
                    journal.error(ctx.cycleId(), "TAKE_PROFIT_FAILED", p.getSymbol(), e.getMessage());
                }
                continue;
            }
            BigDecimal atr = p.getAtr();
            if (atr != null && atr.signum() > 0 && price > p.getAvgCost().doubleValue() + atr.doubleValue()) {
                double candidate = price - props.getRisk().getTrailingAtrMultiple() * atr.doubleValue();
                if (stop == null || candidate > stop.doubleValue() * 1.002) {
                    BigDecimal newStop = BigDecimal.valueOf(candidate).setScale(4, RoundingMode.HALF_UP);
                    broker.updateStops(p.getSymbol(), newStop, null, null);
                    journal.info(ctx.cycleId(), "TRAILING_STOP_RAISED", p.getSymbol(), String.format(Locale.ROOT,
                            "Stop raised %s -> %.2f (price %.2f, %.1f x ATR %.2f)",
                            stop == null ? "-" : String.format(Locale.ROOT, "%.2f", stop.doubleValue()),
                            candidate, price, props.getRisk().getTrailingAtrMultiple(), atr.doubleValue()));
                    trailed++;
                }
            }
        }
        if (!stale.isEmpty()) {
            journal.warn(ctx.cycleId(), "STALE_QUOTE", String.join(",", stale),
                    "No regular-session trade yet; stops and targets checked again at the next risk check");
        }
        String summary = String.format(Locale.ROOT,
                "Checked %d positions (equity %s). Planned sales %d, stop exits %d, take-profit trims %d, trailing stops raised %d, limit fills %d%s%s.",
                positions.size(), fund.equity(), plannedFills, exits, trims, trailed, limitFills,
                stale.isEmpty() ? "" : ", waiting for a session price: " + stale,
                canExecute ? "" : " (market closed: valuation only)");
        return new Result(summary, bigMovers);
    }

    /**
     * Fills resting buy limits whose price was reached (re-checking cash and position limits at fill
     * time) and expires the ones that lapsed.
     */
    private int processLimitOrders(CycleContext ctx, List<TradeDecision> pending, Map<String, Quote> quotes,
                                   boolean canExecute) {
        int fills = 0;
        Instant now = Instant.now();
        for (TradeDecision d : pending) {
            if (d.getExpiresAt() != null && now.isAfter(d.getExpiresAt())) {
                d.setStatus(DecisionStatus.EXPIRED);
                d.setStatusReason("Limit " + d.getLimitPrice() + " not reached before expiry");
                decisionRepository.save(d);
                journal.info(ctx.cycleId(), "LIMIT_ORDER_EXPIRED", d.getSymbol(), d.getStatusReason());
                continue;
            }
            Quote q = quotes.get(d.getSymbol());
            if (!canExecute || q == null || d.getLimitPrice() == null || q.price() > d.getLimitPrice().doubleValue()) {
                continue;
            }
            if (props.getExecution().isRequireMarketOpen() && !market.regularSessionQuote(q)) {
                continue;
            }
            FundSnapshot fund = ledger.snapshot();
            RiskRules rules = new RiskRules(props.getRisk(), props.getExecution());
            Map<String, Double> prices = new HashMap<>();
            prices.put(d.getSymbol(), q.price());
            RiskRules.Result r = rules.apply(List.of(new RiskRules.Proposal(d.getSymbol(), TradeAction.BUY,
                    d.getApprovedNotional(), null, d.getStopLoss(), d.getTakeProfit(),
                    d.getConviction() == null ? 0.5 : d.getConviction().doubleValue())), fund,
                    new RiskRules.Facts(prices, Map.of(), Map.of(), Map.of(), Set.of(), 0,
                            LocalDate.now(ZoneId.of(props.getTimezone())))).get(0);
            if (r.blocked()) {
                d.setStatus(DecisionStatus.REJECTED);
                d.setStatusReason("Limit reached but blocked at fill time: " + r.notesText());
                decisionRepository.save(d);
                journal.warn(ctx.cycleId(), "LIMIT_ORDER_BLOCKED", d.getSymbol(), d.getStatusReason());
                continue;
            }
            try {
                var tech = market.technicals(List.of(d.getSymbol())).get(d.getSymbol());
                BigDecimal atr = tech == null || tech.atr14() == null ? null : BigDecimal.valueOf(tech.atr14());
                Trade t = broker.buy(new PaperBroker.BuyOrder(d.getSymbol(), r.notional(), q.price(), r.stopLoss(),
                        r.takeProfit(), atr, null, d.getPmThesis(), d.getId(), ctx.cycleId()));
                d.setStatus(DecisionStatus.EXECUTED);
                d.setTradeId(t.getId());
                d.setStatusReason(String.format(Locale.ROOT, "Limit %s reached: BUY %s @ %s",
                        d.getLimitPrice().stripTrailingZeros().toPlainString(),
                        t.getQuantity().stripTrailingZeros().toPlainString(), t.getPrice().setScale(2, RoundingMode.HALF_UP)));
                decisionRepository.save(d);
                journal.info(ctx.cycleId(), "LIMIT_ORDER_FILLED", d.getSymbol(), d.getStatusReason());
                fills++;
            } catch (Exception e) {
                d.setStatus(DecisionStatus.FAILED);
                d.setStatusReason("Limit fill failed: " + e.getMessage());
                decisionRepository.save(d);
                journal.error(ctx.cycleId(), "LIMIT_ORDER_FAILED", d.getSymbol(), e.getMessage());
            }
        }
        return fills;
    }
}
