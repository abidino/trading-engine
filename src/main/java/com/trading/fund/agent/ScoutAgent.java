package com.trading.fund.agent;

import com.trading.fund.domain.Lesson;
import com.trading.fund.engine.FundSnapshot;
import com.trading.llm.LlmRequest;
import com.trading.market.model.Fundamentals;
import com.trading.market.ta.Technicals;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * Scout: turns the morning's screener shortlist (already filtered and ranked by code) into a
 * handful of buy candidates worth a full analysis today.
 */
@Component
public class ScoutAgent {

    public static final String NAME = "SCOUT";

    private final AgentRunner runner;

    public ScoutAgent(AgentRunner runner) {
        this.runner = runner;
    }

    public record Idea(String symbol, String sources, Technicals technicals, Fundamentals fundamentals, String social) {
    }

    public record Pick(String symbol, int score, String thesis) {
    }

    public record Result(List<Pick> picks, String notes, UUID callId) {
    }

    public Result pick(CycleContext ctx, List<Idea> ideas, FundSnapshot fund, String regime,
                       List<Lesson> lessons, int maxPicks) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's SCOUT (idea generation). Each morning code screens the US market
                (TradingView screens, most-active and top-gainer lists), drops illiquid / penny / tiny names, and ranks the
                rest by momentum. You see that shortlist and choose the few names that deserve a full analysis today
                as potential BUYS. Prefer liquid leaders in established up-trends, constructive pullbacks to support,
                or breakouts on strong volume with a fundamental reason. Avoid one-day pump spikes (heavy Reddit hype on
                a name that just ran is a warning, not a reason to buy), names reporting
                earnings within days, and anything you cannot explain. Diversify across industries. It is fine to pick
                fewer names than allowed.

                JSON schema:
                {"marketNotes":"one or two sentences on what the shortlist says about the market today",
                 "picks":[{"symbol":"TICKER","score":0-100,"thesis":"why this name, what setup, what would invalidate it"}]}
                """;
        StringBuilder user = new StringBuilder(Prompts.now()).append("\n");
        user.append("Pick at most ").append(maxPicks).append(" symbols from the shortlist below.\n\n");
        user.append("## Market regime\n").append(regime).append("\n\n");
        user.append("## Fund\n").append(Prompts.fund(fund)).append("\n\n");
        user.append("## Lessons from past weekly reviews\n").append(Prompts.lessons(lessons)).append("\n\n");
        user.append("## Shortlist (ranked by code momentum score)\n");
        for (Idea i : ideas) {
            user.append(line(i)).append('\n');
        }

        AgentRunner.AgentResult r = runner.run(ctx, null, LlmRequest.reasoning(NAME, system, user.toString()));
        Set<String> allowed = new LinkedHashSet<>();
        ideas.forEach(i -> allowed.add(i.symbol()));
        List<Pick> picks = new ArrayList<>();
        for (JsonNode p : r.json().path("picks")) {
            String symbol = J.upper(p, "symbol");
            if (symbol != null && allowed.contains(symbol) && picks.stream().noneMatch(x -> x.symbol().equals(symbol))) {
                picks.add(new Pick(symbol, (int) J.clamp(J.dbl(p, "score"), 0, 100, 50), J.str(p, "thesis")));
            }
            if (picks.size() >= maxPicks) {
                break;
            }
        }
        return new Result(picks, J.str(r.json(), "marketNotes"), r.callId());
    }

    private static String line(Idea i) {
        Technicals t = i.technicals();
        Fundamentals f = i.fundamentals();
        return String.format(Locale.ROOT,
                "- %s | sources %s | close %s | trend %s | momentum %.0f | ret20d %s%% ret60d %s%% ret120d %s%% | RSI %s | "
                        + "from 52w high %s%% | ATR %s%% | avg $vol %s | mcap %sM | %s | P/E %s | rev growth %s%% | next earnings %s | %s",
                i.symbol(), i.sources(), Prompts.n2(t.close()), t.trend(), t.momentumScore(),
                Prompts.n1(t.return20d()), Prompts.n1(t.return60d()), Prompts.n1(t.return120d()), Prompts.n1(t.rsi14()),
                Prompts.n1(t.pctFrom52wHigh()), Prompts.n1(t.atrPct()), Prompts.big(t.avgDollarVolume20()),
                f == null ? "-" : Prompts.n0(f.marketCapMillions()),
                f == null || f.industry() == null ? "-" : f.industry(),
                f == null ? "-" : Prompts.n1(f.peTtm()),
                f == null ? "-" : Prompts.n1(f.revenueGrowthYoy()),
                f == null || f.nextEarningsDate() == null ? "-" : f.nextEarningsDate(),
                i.social() == null ? "-" : i.social());
    }
}
