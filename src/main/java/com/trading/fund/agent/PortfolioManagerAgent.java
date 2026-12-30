package com.trading.fund.agent;

import com.trading.fund.domain.Lesson;
import com.trading.fund.domain.TradeAction;
import com.trading.fund.engine.FundSnapshot;
import com.trading.llm.LlmRequest;
import com.trading.market.model.Quote;
import com.trading.market.ta.Technicals;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Portfolio manager: owns the portfolio. Sees the fund, every held name and every candidate with
 * both analysts' reports, and decides what to buy, add, trim, sell or hold — with sizes and levels.
 */
@Component
public class PortfolioManagerAgent {

    public static final String NAME = "PORTFOLIO_MANAGER";

    private final AgentRunner runner;

    public PortfolioManagerAgent(AgentRunner runner) {
        this.runner = runner;
    }

    public record Brief(String symbol, boolean held, Quote quote, Technicals technicals,
                        AnalystView technical, AnalystView fundamental, String scoutThesis, LocalDate nextEarnings,
                        String nextEarningsHour, boolean earningsDecisionRequired) {
    }

    public record Order(String symbol, TradeAction action, Double notionalUsd, Double sellFraction,
                        Double stopLoss, Double takeProfit, Double limitPrice, double conviction, String thesis) {
    }

    public record Plan(String marketView, List<Order> orders, UUID callId) {
    }

    public Plan decide(CycleContext ctx, String cycleLabel, FundSnapshot fund, List<Brief> briefs, String regime,
                       List<Lesson> lessons, String limits, String pendingOrders) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's PORTFOLIO MANAGER. You own the portfolio and its result. For every HELD
                position decide HOLD, ADD, TRIM or SELL; for every CANDIDATE decide BUY or skip it (simply leave it out).
                Size each buy in USD using conviction and volatility: a full-conviction position is around the per-position
                cap, a probe is a third of that. Every buy needs a stopLoss (where the thesis is wrong) and a takeProfit.
                For held names you may raise the stop (never lower it) by returning HOLD with a higher stopLoss.
                Sell when the thesis is broken, not merely because the price dipped — stops already handle that.
                Keep cash when nothing is compelling; cash is a position. Your orders then go through hard risk rules,
                a risk manager and the CIO, so explain each one clearly.
                ENTRY TIMING: if the setup is good but the price is extended, do not skip it and do not chase it —
                place a BUY with a limitPrice at the pullback level you want (e.g. the analyst's entry zone or support).
                A limit order rests until the price trades at or below the limit (checked every few minutes); it is
                cancelled at the next decision cycle unless you return it again, so re-issue the ones you still want.
                Without a limitPrice a buy fills immediately at the market price.
                EARNINGS: a HELD position marked EARNINGS DECISION REQUIRED reports before the fund can trade again in a
                regular session, and the price can gap far past its stop. Decide explicitly: HOLD through the report (only
                when the thesis is strong and the fund can stand a 10-20% gap in that name), TRIM (sellFraction) or SELL.
                Start that thesis with "EARNINGS:" and give the reason.

                JSON schema:
                {"marketView":"2-3 sentences on regime and how you position for it",
                 "orders":[{"symbol":"TICKER","action":"BUY|ADD|TRIM|SELL|HOLD",
                            "notionalUsd":number|null (BUY/ADD only),
                            "sellFraction":number|null (TRIM only, 0.1-0.9),
                            "limitPrice":number|null (BUY/ADD only: rest a limit order instead of buying now),
                            "stopLoss":number|null,"takeProfit":number|null,
                            "conviction":0.0-1.0,"thesis":"why, what would prove it wrong"}]}
                Return one order for EVERY held symbol (HOLD if nothing changes) and orders only for candidates you buy.
                """;
        StringBuilder user = new StringBuilder(Prompts.now()).append("\n");
        user.append("Cycle: ").append(cycleLabel).append("\n\n");
        user.append("## Hard limits enforced by code after you answer\n").append(limits).append("\n\n");
        user.append("## Market regime\n").append(regime).append("\n\n");
        user.append("## Fund\n").append(Prompts.fund(fund)).append("\n\n");
        user.append("## Resting limit orders (cancelled when you answer unless you return them again)\n")
                .append(pendingOrders == null || pendingOrders.isBlank() ? "None." : pendingOrders).append("\n\n");
        user.append("## Lessons from past weekly reviews\n").append(Prompts.lessons(lessons)).append("\n\n");
        user.append("## Symbols\n");
        for (Brief b : briefs) {
            user.append(brief(b)).append('\n');
        }

        AgentRunner.AgentResult r = runner.run(ctx, null, LlmRequest.reasoning(NAME, system, user.toString()));
        Set<String> known = new LinkedHashSet<>();
        briefs.forEach(b -> known.add(b.symbol()));
        List<Order> orders = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode o : r.json().path("orders")) {
            String symbol = J.upper(o, "symbol");
            TradeAction action = parseAction(J.upper(o, "action"));
            if (symbol == null || action == null || !known.contains(symbol) || !seen.add(symbol)) {
                continue;
            }
            orders.add(new Order(symbol, action, J.dbl(o, "notionalUsd"), J.dbl(o, "sellFraction"),
                    J.dbl(o, "stopLoss"), J.dbl(o, "takeProfit"), J.dbl(o, "limitPrice"),
                    J.clamp(J.dbl(o, "conviction"), 0, 1, 0.5), J.str(o, "thesis")));
        }
        return new Plan(J.str(r.json(), "marketView"), orders, r.callId());
    }

    private static TradeAction parseAction(String s) {
        if (s == null) {
            return null;
        }
        try {
            return TradeAction.valueOf(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String brief(Brief b) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "### %s (%s) last=%s%n", b.symbol(), b.held() ? "HELD" : "CANDIDATE",
                b.quote() == null ? "-" : Prompts.n2(b.quote().price())));
        sb.append("Quote: ").append(Prompts.quote(b.quote())).append('\n');
        Technicals t = b.technicals();
        if (t != null) {
            sb.append(String.format(Locale.ROOT,
                    "Key technicals: trend %s, RSI %s, ATR %s (%s%%), EMA20 %s, EMA50 %s, support %s, resistance %s, ret20d %s%%%n",
                    t.trend(), Prompts.n1(t.rsi14()), Prompts.n2(t.atr14()), Prompts.n1(t.atrPct()),
                    Prompts.n2(t.ema20()), Prompts.n2(t.ema50()), Prompts.n2(t.nearestSupport()),
                    Prompts.n2(t.nearestResistance()), Prompts.n1(t.return20d())));
        }
        sb.append("Next earnings: ").append(com.trading.fund.engine.EarningsWatch.describe(b.nextEarnings(), b.nextEarningsHour()))
                .append(b.earningsDecisionRequired() ? " — EARNINGS DECISION REQUIRED (reports before the next regular session)" : "")
                .append('\n');
        if (b.scoutThesis() != null) {
            sb.append("Scout thesis: ").append(Prompts.truncate(b.scoutThesis(), 400)).append('\n');
        }
        sb.append("Technical analyst: ").append(b.technical() == null ? "unavailable" : b.technical().payload()).append('\n');
        sb.append("Fundamental analyst: ").append(b.fundamental() == null ? "unavailable" : b.fundamental().payload()).append('\n');
        return sb.toString();
    }
}
