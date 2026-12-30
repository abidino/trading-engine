package com.trading.fund.agent;

import com.trading.fund.domain.Lesson;
import com.trading.llm.LlmRequest;
import com.trading.market.model.MacroIndicator;
import com.trading.market.model.NewsItem;
import com.trading.market.model.SocialBuzz;
import com.trading.market.ta.Technicals;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Macro & sentiment analyst: reads the market-wide picture once per decision cycle — macro and
 * market headlines, volatility and rates, index and sector trends, retail social attention — and
 * writes the market brief every other agent works from.
 */
@Component
public class MacroAnalystAgent {

    public static final String NAME = "MACRO_ANALYST";
    public static final String MARKET_SYMBOL = "MARKET";

    private final AgentRunner runner;

    public MacroAnalystAgent(AgentRunner runner) {
        this.runner = runner;
    }

    public record Brief(String regime, double confidence, String summary, String text, JsonNode payload, UUID callId) {
    }

    public Brief analyze(CycleContext ctx, String indexTable, Map<String, Technicals> etfs, List<MacroIndicator> indicators,
                         List<NewsItem> news, Map<String, SocialBuzz> social, List<Lesson> lessons) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's MACRO & SENTIMENT ANALYST. Before the team looks at single stocks, you read
                the whole market: macro and market headlines (central banks, inflation, growth, geopolitics, earnings
                season), volatility and rates, index and sector trends (where money is rotating), and what retail
                traders on Reddit are crowding into. Separate MACRO drivers (affect everything) from MICRO noise
                (single-company stories). Say how aggressive the fund should be right now. Hype on Reddit is a risk
                flag (crowded, fragile), not a buy signal. Base everything on the data given.

                JSON schema:
                {"regime":"RISK_ON|NEUTRAL|RISK_OFF","confidence":0.0-1.0,
                 "summary":"3-4 sentences: the market today and why",
                 "macroDrivers":["..."],"risks":["upcoming or developing risks"],
                 "favoredSectors":["..."],"avoidSectors":["..."],
                 "socialHeat":"one sentence on what retail is crowding into",
                 "guidance":"one sentence for the portfolio manager: how much risk to take and what to prefer"}
                """;
        StringBuilder user = new StringBuilder(Prompts.now()).append("\n\n");
        user.append("## Indices\n").append(indexTable).append("\n\n");
        user.append("## Sector and asset ETFs (daily)\n");
        etfs.forEach((s, t) -> user.append(String.format(Locale.ROOT,
                "- %s: trend %s, 5d %s%%, 20d %s%%, 60d %s%%, RSI %s, from 52w high %s%%%n",
                s, t.trend(), Prompts.n1(t.return5d()), Prompts.n1(t.return20d()), Prompts.n1(t.return60d()),
                Prompts.n1(t.rsi14()), Prompts.n1(t.pctFrom52wHigh()))));
        user.append("\n## Macro indicators (FRED, daily close, 1-day lag)\n");
        if (indicators.isEmpty()) {
            user.append("Unavailable.\n");
        }
        for (MacroIndicator m : indicators) {
            user.append(String.format(Locale.ROOT, "- %s (%s): %s on %s, previous %s, a week ago %s%n",
                    m.name(), m.id(), Prompts.n2(m.value()), m.date(), Prompts.n2(m.previous()), Prompts.n2(m.weekAgo())));
        }
        user.append("\n## Market and macro headlines (newest first)\n").append(Prompts.news(news)).append("\n\n");
        user.append("## Reddit attention (ApeWisdom, top tickers by mentions in 24h)\n");
        if (social.isEmpty()) {
            user.append("Unavailable.\n");
        }
        social.values().stream().limit(25).forEach(b -> user.append(String.format(Locale.ROOT,
                "- #%d %s: %d mentions (%+.0f%% vs 24h ago), %d upvotes%n",
                b.rank(), b.symbol(), b.mentions(), b.mentionChangePct(), b.upvotes())));
        user.append("\n## Lessons from past weekly reviews\n").append(Prompts.lessons(lessons));

        AgentRunner.AgentResult r = runner.run(ctx, MARKET_SYMBOL, LlmRequest.reasoning(NAME, system, user.toString()));
        return fromJson(r.json(), r.callId());
    }

    /** Builds the brief (and the text every other agent sees) from the agent's JSON. */
    public static Brief fromJson(JsonNode j, UUID callId) {
        String regime = J.upper(j, "regime");
        if (regime == null || !List.of("RISK_ON", "NEUTRAL", "RISK_OFF").contains(regime)) {
            regime = "NEUTRAL";
        }
        double confidence = J.clamp(J.dbl(j, "confidence"), 0, 1, 0.5);
        String summary = J.str(j, "summary");
        String text = String.format(Locale.ROOT, """
                        Macro analyst: regime %s (confidence %.2f). %s
                        Macro drivers: %s
                        Risks: %s
                        Favoured sectors: %s | avoid: %s
                        Retail/social: %s
                        Guidance: %s""",
                regime, confidence, summary == null ? "" : summary,
                String.join("; ", J.strings(j, "macroDrivers")), String.join("; ", J.strings(j, "risks")),
                String.join(", ", J.strings(j, "favoredSectors")), String.join(", ", J.strings(j, "avoidSectors")),
                J.str(j, "socialHeat") == null ? "-" : J.str(j, "socialHeat"),
                J.str(j, "guidance") == null ? "-" : J.str(j, "guidance"));
        return new Brief(regime, confidence, summary, text, j, callId);
    }
}
