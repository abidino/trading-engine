package com.trading.fund.engine;

import com.trading.fund.domain.TradeAction;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Hard risk limits enforced in code before any LLM reviewer sees an order. The LLM agents can
 * only make an order smaller or cancel it — they can never get past these rules.
 *
 * <p>Pure logic (no Spring, no IO) so every rule is unit-testable.</p>
 */
public class RiskRules {

    private final FundProperties.Risk limits;
    private final FundProperties.Execution execution;
    private final double commission;
    private final double minOrder;

    public RiskRules(FundProperties.Risk limits, FundProperties.Execution execution) {
        this.limits = limits;
        this.execution = execution;
        this.commission = execution.getCommissionPerOrder().doubleValue();
        this.minOrder = minimumOrder(execution);
    }

    /**
     * Smallest buy worth making: the configured floor, or the size at which one buy plus one sell
     * commission stays within {@code max-round-trip-commission-pct} of the position.
     */
    public static double minimumOrder(FundProperties.Execution execution) {
        double c = execution.getCommissionPerOrder().doubleValue();
        double pct = execution.getMaxRoundTripCommissionPct();
        double byCommission = c > 0 && pct > 0 ? 2 * c / (pct / 100.0) : 0;
        return Math.max(execution.getMinOrderUsd().doubleValue(), byCommission);
    }

    /** An order as proposed by the portfolio manager. */
    public record Proposal(String symbol, TradeAction action, BigDecimal notional, Double sellFraction,
                           BigDecimal stopLoss, BigDecimal takeProfit, double conviction) {
    }

    /** Market and history facts the rules need. */
    public record Facts(
            Map<String, Double> prices,
            Map<String, Double> atr,
            Map<String, String> sectors,
            Map<String, LocalDate> nextEarnings,
            Set<String> recentlyStoppedOut,
            double todayLossPct,
            LocalDate today) {
    }

    /** Outcome for one proposal. {@code action} may differ from the proposal (BUY on a held name becomes ADD). */
    public record Result(String symbol, TradeAction action, boolean blocked, BigDecimal notional,
                         double sellFraction, BigDecimal stopLoss, BigDecimal takeProfit, List<String> notes) {
        public String notesText() {
            return String.join("; ", notes);
        }
    }

    public List<Result> apply(List<Proposal> proposals, FundSnapshot fund, Facts facts) {
        double equity = fund.equity().doubleValue();
        Map<String, Result> results = new HashMap<>();

        // 1) Sells first: they free cash for the buys.
        double expectedProceeds = 0;
        for (Proposal p : proposals) {
            if (p.action().isSell()) {
                Result r = checkSell(p, fund, facts);
                results.put(p.symbol(), r);
                if (!r.blocked()) {
                    FundSnapshot.Holding h = fund.holding(p.symbol());
                    expectedProceeds += h.marketValue().doubleValue() * r.sellFraction();
                }
            } else if (p.action() == TradeAction.HOLD) {
                results.put(p.symbol(), checkHold(p, fund, facts));
            }
        }

        // 2) Buys by conviction, each one consuming the remaining budget.
        double minCash = equity * limits.getMinCashPct() / 100.0;
        double budget = fund.cash().doubleValue() + expectedProceeds - minCash;
        int openAfterSells = (int) fund.holdings().stream()
                .filter(h -> {
                    Result r = results.get(h.symbol());
                    return r == null || r.blocked() || r.action() != TradeAction.SELL;
                }).count();
        int newPositions = 0;
        Map<String, Double> sectorValue = new HashMap<>();
        for (FundSnapshot.Holding h : fund.holdings()) {
            sectorValue.merge(sectorOf(h.symbol(), h.sector(), facts), h.marketValue().doubleValue(), Double::sum);
        }

        List<Proposal> buys = proposals.stream()
                .filter(p -> p.action().isBuy())
                .sorted(Comparator.comparingDouble(Proposal::conviction).reversed())
                .toList();
        for (Proposal p : buys) {
            List<String> notes = new ArrayList<>();
            boolean held = fund.holds(p.symbol());
            TradeAction action = held ? TradeAction.ADD : TradeAction.BUY;
            if (action != p.action()) {
                notes.add(p.action() + " treated as " + action + (held ? " (already held)" : " (not held)"));
            }
            Double price = facts.prices().get(p.symbol());
            String block = buyBlockReason(p.symbol(), price, held, openAfterSells, newPositions, fund, facts);
            if (block != null) {
                results.put(p.symbol(), blocked(p.symbol(), action, notes, block));
                continue;
            }

            double notional = p.notional() == null ? 0 : p.notional().doubleValue();
            if (fund.drawdownPct() >= limits.getDrawdownReducePct()) {
                notional /= 2;
                notes.add(String.format("size halved: fund drawdown %.1f%% >= %.1f%%", fund.drawdownPct(), limits.getDrawdownReducePct()));
            }
            double existing = held ? fund.holding(p.symbol()).marketValue().doubleValue() : 0;
            double positionCap = equity * limits.getMaxPositionPct() / 100.0 - existing;
            if (notional > positionCap) {
                notes.add(String.format("capped to %.0f%% of equity per position (%.2f -> %.2f)",
                        limits.getMaxPositionPct(), notional, Math.max(0, positionCap)));
                notional = positionCap;
            }
            String sector = sectorOf(p.symbol(), null, facts);
            double sectorCap = equity * limits.getMaxSectorPct() / 100.0 - sectorValue.getOrDefault(sector, 0.0);
            if (notional > sectorCap) {
                notes.add(String.format("capped by %.0f%% sector limit for %s (%.2f -> %.2f)",
                        limits.getMaxSectorPct(), sector, notional, Math.max(0, sectorCap)));
                notional = sectorCap;
            }
            if (notional > budget) {
                notes.add(String.format("capped by available cash after %.0f%% reserve (%.2f -> %.2f)",
                        limits.getMinCashPct(), notional, Math.max(0, budget)));
                notional = budget;
            }
            if (notional < minOrder) {
                results.put(p.symbol(), blocked(p.symbol(), action, notes, String.format(
                        "order size %.2f below the %.2f minimum (a buy + sell costs %.2f in commissions)",
                        Math.max(0, notional), minOrder, 2 * commission)));
                continue;
            }

            BigDecimal stop = normaliseStop(p.symbol(), p.stopLoss(), price, facts.atr().get(p.symbol()), notes);
            BigDecimal target = normaliseTarget(p.takeProfit(), price, stop, notes);
            double gainAtTarget = notional * (target.doubleValue() / price - 1);
            double requiredGain = execution.getMinTargetToCommissionRatio() * 2 * commission;
            if (commission > 0 && gainAtTarget < requiredGain) {
                results.put(p.symbol(), blocked(p.symbol(), action, notes, String.format(
                        "gain at target %.2f USD does not cover %.1fx the %.2f USD round-trip commission",
                        gainAtTarget, execution.getMinTargetToCommissionRatio(), 2 * commission)));
                continue;
            }

            budget -= notional;
            sectorValue.merge(sector, notional, Double::sum);
            if (!held) {
                newPositions++;
                openAfterSells++;
            }
            results.put(p.symbol(), new Result(p.symbol(), action, false,
                    BigDecimal.valueOf(notional).setScale(2, RoundingMode.DOWN), 0, stop, target, notes));
        }

        List<Result> ordered = new ArrayList<>();
        for (Proposal p : proposals) {
            Result r = results.get(p.symbol());
            if (r != null && !ordered.contains(r)) {
                ordered.add(r);
            }
        }
        return ordered;
    }

    private String buyBlockReason(String symbol, Double price, boolean held, int openPositions, int newPositions,
                                  FundSnapshot fund, Facts facts) {
        if (price == null || price <= 0) {
            return "no live price";
        }
        if (price < limits.getMinPrice()) {
            return String.format("price %.2f below minimum %.2f", price, limits.getMinPrice());
        }
        if (fund.drawdownPct() >= limits.getDrawdownHaltPct()) {
            return String.format("fund drawdown %.1f%% >= halt level %.1f%% — no new buys", fund.drawdownPct(), limits.getDrawdownHaltPct());
        }
        if (facts.todayLossPct() >= limits.getDailyLossHaltPct()) {
            return String.format("fund is down %.1f%% today (halt at %.1f%%) — no new buys today", facts.todayLossPct(), limits.getDailyLossHaltPct());
        }
        LocalDate earnings = facts.nextEarnings().get(symbol);
        if (earnings != null) {
            long days = ChronoUnit.DAYS.between(facts.today(), earnings);
            if (days >= 0 && days <= limits.getEarningsBlackoutDays()) {
                return "earnings on " + earnings + " (within " + limits.getEarningsBlackoutDays() + "-day blackout)";
            }
        }
        if (facts.recentlyStoppedOut().contains(symbol)) {
            return "stopped out within the last " + limits.getReentryCooldownDays() + " days (re-entry cooldown)";
        }
        if (!held) {
            if (openPositions >= limits.getMaxPositions()) {
                return "max " + limits.getMaxPositions() + " positions reached";
            }
            if (newPositions >= limits.getMaxNewPositionsPerCycle()) {
                return "max " + limits.getMaxNewPositionsPerCycle() + " new positions per cycle reached";
            }
        }
        return null;
    }

    private Result checkSell(Proposal p, FundSnapshot fund, Facts facts) {
        List<String> notes = new ArrayList<>();
        if (!fund.holds(p.symbol())) {
            return blocked(p.symbol(), p.action(), notes, "not held");
        }
        if (facts.prices().get(p.symbol()) == null) {
            return blocked(p.symbol(), p.action(), notes, "no live price");
        }
        double fraction;
        double positionValue = fund.holding(p.symbol()).marketValue().doubleValue();
        if (p.action() == TradeAction.SELL) {
            fraction = 1.0;
        } else if (positionValue < 2 * minOrder) {
            // Splitting a small position pays a full commission for a tiny sale: close it or keep it.
            fraction = 1.0;
            notes.add(String.format("TRIM of a %.2f USD position turned into a full SELL (too small to split after commissions)",
                    positionValue));
        } else {
            double requested = p.sellFraction() == null ? 0.5 : p.sellFraction();
            fraction = Math.max(0.1, Math.min(0.9, requested));
            if (fraction != requested) {
                notes.add(String.format("trim fraction %.2f clamped to %.2f", requested, fraction));
            }
        }
        return new Result(p.symbol(), p.action(), false, null, fraction, null, null, notes);
    }

    private Result checkHold(Proposal p, FundSnapshot fund, Facts facts) {
        List<String> notes = new ArrayList<>();
        BigDecimal newStop = null;
        FundSnapshot.Holding h = fund.holding(p.symbol());
        Double price = facts.prices().get(p.symbol());
        if (h != null && p.stopLoss() != null && price != null) {
            boolean raises = h.stopLoss() == null || p.stopLoss().compareTo(h.stopLoss()) > 0;
            if (raises && p.stopLoss().doubleValue() < price) {
                newStop = p.stopLoss();
                notes.add("stop raised to " + p.stopLoss());
            } else if (h.stopLoss() != null && p.stopLoss().compareTo(h.stopLoss()) < 0) {
                notes.add("stop change ignored: stops only move up");
            }
        }
        return new Result(p.symbol(), TradeAction.HOLD, false, null, 0, newStop, null, notes);
    }

    private BigDecimal normaliseStop(String symbol, BigDecimal proposed, double price, Double atr, List<String> notes) {
        double stop;
        if (proposed == null || proposed.doubleValue() <= 0 || proposed.doubleValue() >= price) {
            stop = atr != null ? price - 2 * atr : price * (1 - limits.getMaxStopPct() / 200.0);
            notes.add(String.format("stop missing/invalid — set to %.2f", stop));
        } else {
            stop = proposed.doubleValue();
        }
        double distPct = (price - stop) / price * 100.0;
        if (distPct < limits.getMinStopPct()) {
            stop = price * (1 - limits.getMinStopPct() / 100.0);
            notes.add(String.format("stop widened to %.0f%% below price (%.2f)", limits.getMinStopPct(), stop));
        } else if (distPct > limits.getMaxStopPct()) {
            stop = price * (1 - limits.getMaxStopPct() / 100.0);
            notes.add(String.format("stop tightened to %.0f%% below price (%.2f)", limits.getMaxStopPct(), stop));
        }
        return BigDecimal.valueOf(stop).setScale(4, RoundingMode.HALF_UP);
    }

    private BigDecimal normaliseTarget(BigDecimal proposed, double price, BigDecimal stop, List<String> notes) {
        double risk = price - stop.doubleValue();
        if (proposed == null || proposed.doubleValue() <= price) {
            double target = price + 2 * risk;
            notes.add(String.format("take-profit missing/invalid — set to 2R (%.2f)", target));
            return BigDecimal.valueOf(target).setScale(4, RoundingMode.HALF_UP);
        }
        return proposed;
    }

    private static String sectorOf(String symbol, String known, Facts facts) {
        String s = facts.sectors().get(symbol);
        if (s == null || s.isBlank()) {
            s = known;
        }
        return s == null || s.isBlank() ? "Unknown" : s;
    }

    private static Result blocked(String symbol, TradeAction action, List<String> notes, String reason) {
        List<String> all = new ArrayList<>(notes);
        all.add("BLOCKED: " + reason);
        return new Result(symbol, action, true, BigDecimal.ZERO, 0, null, null, all);
    }
}
