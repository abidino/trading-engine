package com.trading.fund.agent;

import com.trading.fund.domain.Lesson;
import com.trading.llm.LlmRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Pre-open check: before the regular session it reads what happened overnight to every holding
 * (news, earnings, the pre-market price) and plans the open — sell or trim at the open, tighten the
 * stop, or hold. It does not trade; a planned sale fills at the first regular-session price.
 */
@Component
public class PreOpenAgent {

    public static final String NAME = "PRE_OPEN";

    public enum Action { HOLD, SELL, TRIM, TIGHTEN_STOP }

    private final AgentRunner runner;

    public PreOpenAgent(AgentRunner runner) {
        this.runner = runner;
    }

    /** A holding as the pre-open check sees it. Prices are USD; {@code lastClose} is the last regular close. */
    public record Holding(String symbol, double quantity, double avgCost, Double lastClose, Double latestPrint,
                          String latestPrintAt, Double stopLoss, Double takeProfit, String sector, String thesis,
                          String openedAt, String earnings, boolean earningsDecisionRequired, String news) {
    }

    public record PlanItem(Action action, Double sellFraction, Double newStop, String reason) {
    }

    public record Plan(String summary, Map<String, PlanItem> items, UUID callId) {
    }

    public Plan plan(CycleContext ctx, List<Holding> holdings, String marketContext, List<Lesson> lessons) {
        String system = Prompts.MANDATE + """

                ROLE: You run the fund's PRE-OPEN CHECK, about 45 minutes before the regular session opens. For every
                HELD position read what happened since the last close — company news, an earnings report, a pre-market
                price far from the close — and plan the open:
                  HOLD          nothing material changed (the default: most mornings are quiet);
                  SELL          the thesis is broken by new information (guidance cut, failed trial, fraud, a deal that caps
                                the price, a collapse after earnings) — sell the whole position at the open;
                  TRIM          the risk rose but the thesis is not dead (e.g. a big gap up into resistance, or an uncertain
                                report) — sell sellFraction (0.25-0.75) at the open;
                  TIGHTEN_STOP  keep it but protect it — newStop must be above the current stop and below the last close.
                Pre-market prices are thin quotes from one venue and often reverse at the open: never sell on a price
                move alone without a reason in the news or the report. A planned sale fills at the first regular-session
                price, whatever it is, and pays the commission, so do not sell what a normal stop already protects.
                Positions marked EARNINGS DECISION REQUIRED report before the next regular session: say explicitly
                whether to hold through the report and why.

                JSON schema:
                {"summary":"2-3 sentences: what happened overnight and the plan for the open",
                 "plans":[{"symbol":"TICKER","action":"HOLD|SELL|TRIM|TIGHTEN_STOP","sellFraction":number|null,
                           "newStop":number|null,"reason":"the specific news or fact behind the action"}]}
                Return exactly one plan per held symbol.
                """;
        StringBuilder user = new StringBuilder(Prompts.now()).append("\n\n");
        user.append("## Market overnight\n").append(marketContext).append("\n\n");
        user.append("## Lessons from past weekly reviews\n").append(Prompts.lessons(lessons)).append("\n\n");
        user.append("## Holdings\n");
        for (Holding h : holdings) {
            user.append(String.format(Locale.ROOT,
                    "### HOLDING %s qty=%s avgCost=%s lastClose=%s latestPrint=%s at %s (gap vs close %s%%)%n"
                            + "stop=%s target=%s sector=%s opened=%s%n"
                            + "Next earnings: %s%s%n"
                            + "Thesis: %s%n"
                            + "News (newest first):%n%s%n",
                    h.symbol(), Prompts.n3(h.quantity()), Prompts.n2(h.avgCost()), Prompts.n2(h.lastClose()),
                    Prompts.n2(h.latestPrint()), h.latestPrintAt() == null ? "-" : h.latestPrintAt(),
                    Prompts.n1(gapPct(h)), Prompts.n2(h.stopLoss()), Prompts.n2(h.takeProfit()),
                    h.sector() == null ? "-" : h.sector(), h.openedAt(), h.earnings(),
                    h.earningsDecisionRequired() ? " — EARNINGS DECISION REQUIRED" : "",
                    Prompts.truncate(h.thesis(), 400), h.news()));
        }

        AgentRunner.AgentResult r = runner.run(ctx, null, LlmRequest.reasoning(NAME, system, user.toString()));
        Set<String> held = new java.util.HashSet<>();
        holdings.forEach(h -> held.add(h.symbol()));
        Map<String, PlanItem> items = new LinkedHashMap<>();
        for (JsonNode p : r.json().path("plans")) {
            String symbol = J.upper(p, "symbol");
            Action action = parse(J.upper(p, "action"));
            if (symbol == null || action == null || !held.contains(symbol)) {
                continue;
            }
            items.putIfAbsent(symbol, new PlanItem(action, J.dbl(p, "sellFraction"), J.dbl(p, "newStop"), J.str(p, "reason")));
        }
        return new Plan(J.str(r.json(), "summary"), items, r.callId());
    }

    private static Double gapPct(Holding h) {
        if (h.lastClose() == null || h.latestPrint() == null || h.lastClose() <= 0) {
            return null;
        }
        return (h.latestPrint() / h.lastClose() - 1) * 100;
    }

    private static Action parse(String s) {
        if (s == null) {
            return null;
        }
        try {
            return Action.valueOf(s.replace("SELL_AT_OPEN", "SELL").replace("TRIM_AT_OPEN", "TRIM"));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
