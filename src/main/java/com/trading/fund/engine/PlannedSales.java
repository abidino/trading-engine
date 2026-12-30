package com.trading.fund.engine;

import com.trading.fund.domain.DecisionStatus;
import com.trading.fund.domain.FundPosition;
import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeDecision;
import com.trading.fund.domain.TradeReason;
import com.trading.fund.repo.TradeDecisionRepository;
import com.trading.market.model.Quote;
import org.springframework.stereotype.Service;

import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Fills the sales the pre-open check planned, at the first regular-session price. Called at the
 * start of every risk check and decision cycle, so whichever runs first after the open sells.
 * A sale that finds no regular-session price yet waits for the next call; one still unfilled at
 * the close expires.
 */
@Service
public class PlannedSales {

    private final FundProperties props;
    private final MarketService market;
    private final FundLedger ledger;
    private final PaperBroker broker;
    private final Journal journal;
    private final TradeDecisionRepository decisionRepository;

    public PlannedSales(FundProperties props, MarketService market, FundLedger ledger, PaperBroker broker,
                        Journal journal, TradeDecisionRepository decisionRepository) {
        this.props = props;
        this.market = market;
        this.ledger = ledger;
        this.broker = broker;
        this.journal = journal;
        this.decisionRepository = decisionRepository;
    }

    /** Sales still waiting for the open. */
    public List<TradeDecision> waiting() {
        return decisionRepository.findByStatusOrderByCreatedAtAsc(DecisionStatus.PENDING).stream()
                .filter(d -> d.getAction().isSell()).toList();
    }

    /** Executes the waiting sales that can fill now; returns how many filled. */
    public int execute(UUID cycleId) {
        List<TradeDecision> waiting = waiting();
        if (waiting.isEmpty()) {
            return 0;
        }
        boolean enforceSession = props.getExecution().isRequireMarketOpen();
        Instant now = Instant.now();
        boolean open = market.clock().open();
        Map<String, FundPosition> positions = ledger.positions().stream()
                .collect(Collectors.toMap(FundPosition::getSymbol, Function.identity()));
        Map<String, Quote> quotes = open || !enforceSession
                ? market.quotes(waiting.stream().map(TradeDecision::getSymbol).toList()) : Map.of();
        int filled = 0;
        for (TradeDecision d : waiting) {
            if (d.getExpiresAt() != null && now.isAfter(d.getExpiresAt())) {
                close(d, DecisionStatus.EXPIRED, "No regular-session price before the close; the planned sale lapsed");
                journal.warn(cycleId, "PLANNED_SALE_EXPIRED", d.getSymbol(), d.getStatusReason());
                continue;
            }
            FundPosition p = positions.get(d.getSymbol());
            if (p == null) {
                close(d, DecisionStatus.CANCELLED, "Position already closed before the planned sale");
                journal.info(cycleId, "PLANNED_SALE_CANCELLED", d.getSymbol(), d.getStatusReason());
                continue;
            }
            if (enforceSession && !open) {
                continue;
            }
            Quote q = quotes.get(d.getSymbol());
            if (q == null || (enforceSession && !market.regularSessionQuote(q))) {
                continue; // no regular-session print yet: try again at the next check
            }
            double fraction = d.getSellFraction() == null ? 1.0 : d.getSellFraction().doubleValue();
            String note = "";
            if (fraction < 0.999 && p.getQuantity().doubleValue() * q.price() < 2 * RiskRules.minimumOrder(props.getExecution())) {
                fraction = 1.0;
                note = " (position too small to split after commissions: sold in full)";
            }
            try {
                Trade t = broker.sell(d.getSymbol(), fraction, q.price(), TradeReason.PRE_OPEN_PLAN, d.getId(), cycleId);
                d.setStatus(DecisionStatus.EXECUTED);
                d.setTradeId(t.getId());
                d.setStatusReason(String.format(Locale.ROOT, "Planned sale filled at the open: SELL %s @ %s%s%s",
                        t.getQuantity().stripTrailingZeros().toPlainString(), t.getPrice().setScale(2, RoundingMode.HALF_UP),
                        gapNote(d, q.price()), note));
                decisionRepository.save(d);
                journal.info(cycleId, "PLANNED_SALE_FILLED", d.getSymbol(), d.getStatusReason() + ", realized P/L " + t.getRealizedPnl());
                filled++;
            } catch (Exception e) {
                close(d, DecisionStatus.FAILED, "Planned sale failed: " + e.getMessage());
                journal.error(cycleId, "PLANNED_SALE_FAILED", d.getSymbol(), e.getMessage());
            }
        }
        return filled;
    }

    private static String gapNote(TradeDecision d, double price) {
        if (d.getPriceAtDecision() == null || d.getPriceAtDecision().signum() <= 0) {
            return "";
        }
        return String.format(Locale.ROOT, ", %+.1f%% vs the last close %.2f",
                (price / d.getPriceAtDecision().doubleValue() - 1) * 100, d.getPriceAtDecision().doubleValue());
    }

    private void close(TradeDecision d, DecisionStatus status, String reason) {
        d.setStatus(status);
        d.setStatusReason(reason);
        decisionRepository.save(d);
    }
}
