package com.trading.fund.agent;

import com.trading.fund.domain.Lesson;
import com.trading.fund.engine.FundSnapshot;
import com.trading.llm.LlmRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Risk manager: reviews the orders that survived the hard rules at portfolio level (concentration,
 * correlation, event risk, sizing versus volatility) and may approve, reduce or reject each one.
 * It can never increase a size.
 */
@Component
public class RiskManagerAgent {

    public static final String NAME = "RISK_MANAGER";

    private final AgentRunner runner;

    public RiskManagerAgent(AgentRunner runner) {
        this.runner = runner;
    }

    /** An order as the risk manager sees it. */
    public record Item(String symbol, String action, Double notional, Double sellFraction, Double stopLoss,
                       Double takeProfit, Double limitPrice, double conviction, Double price, Double atrPct, String sector,
                       String nextEarnings, String technicalStance, String fundamentalStance, String thesis,
                       String ruleNotes) {
    }

    public record Verdict(String verdict, Double approvedNotional, String reason) {
    }

    public record Review(String assessment, Map<String, Verdict> verdicts, UUID callId) {
    }

    public Review review(CycleContext ctx, FundSnapshot fund, List<Item> items, String regime,
                         List<Lesson> lessons, String limits) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's RISK MANAGER. The portfolio manager proposed the orders below and hard rules
                already applied position/sector/cash caps. Your job is the judgement code cannot do: correlated bets
                (several names that are really the same trade), sizing that ignores volatility, stops that sit inside
                normal noise, chasing extended moves, adding to losers, event risk, and whether the whole book after these
                orders matches the market regime. For each order answer APPROVE, REDUCE (give a smaller approvedNotionalUsd)
                or REJECT. A buy with a limit is a resting order that fills only on a pullback to that price — judge
                it at the limit. Sells and trims reduce risk: approve them unless clearly mistaken. You may never
                increase a size.

                JSON schema:
                {"assessment":"2-3 sentences on portfolio risk after these orders",
                 "verdicts":[{"symbol":"TICKER","verdict":"APPROVE|REDUCE|REJECT","approvedNotionalUsd":number|null,
                              "reason":"specific reason"}]}
                Return exactly one verdict per order.
                """;
        StringBuilder user = new StringBuilder(Prompts.now()).append("\n\n");
        user.append("## Hard limits\n").append(limits).append("\n\n");
        user.append("## Market regime\n").append(regime).append("\n\n");
        user.append("## Fund before these orders\n").append(Prompts.fund(fund)).append("\n\n");
        user.append("## Lessons from past weekly reviews\n").append(Prompts.lessons(lessons)).append("\n\n");
        user.append("## Orders\n");
        for (Item i : items) {
            user.append(String.format(Locale.ROOT,
                    "ORDER %s action=%s notional=%s sellFraction=%s limit=%s stop=%s target=%s conviction=%.2f price=%s atrPct=%s "
                            + "sector=%s nextEarnings=%s technical=%s fundamental=%s%n  thesis: %s%n  rule notes: %s%n",
                    i.symbol(), i.action(), Prompts.n2(i.notional()), Prompts.n2(i.sellFraction()),
                    i.limitPrice() == null ? "market" : Prompts.n2(i.limitPrice()), Prompts.n2(i.stopLoss()), Prompts.n2(i.takeProfit()), i.conviction(), Prompts.n2(i.price()),
                    Prompts.n1(i.atrPct()), i.sector() == null ? "-" : i.sector(),
                    i.nextEarnings() == null ? "-" : i.nextEarnings(),
                    i.technicalStance(), i.fundamentalStance(), Prompts.truncate(i.thesis(), 500),
                    i.ruleNotes() == null || i.ruleNotes().isBlank() ? "none" : i.ruleNotes()));
        }

        AgentRunner.AgentResult r = runner.run(ctx, null, LlmRequest.reasoning(NAME, system, user.toString()));
        Map<String, Verdict> verdicts = new HashMap<>();
        for (JsonNode v : r.json().path("verdicts")) {
            String symbol = J.upper(v, "symbol");
            String verdict = J.upper(v, "verdict");
            if (symbol == null || verdict == null) {
                continue;
            }
            if (!verdict.equals("APPROVE") && !verdict.equals("REDUCE") && !verdict.equals("REJECT")) {
                verdict = "REJECT";
            }
            verdicts.putIfAbsent(symbol, new Verdict(verdict, J.dbl(v, "approvedNotionalUsd"), J.str(v, "reason")));
        }
        return new Review(J.str(r.json(), "assessment"), verdicts, r.callId());
    }
}
