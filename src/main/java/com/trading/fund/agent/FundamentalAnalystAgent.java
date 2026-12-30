package com.trading.fund.agent;

import com.trading.fund.engine.FundSnapshot;
import com.trading.llm.LlmRequest;
import com.trading.market.model.Fundamentals;
import com.trading.market.model.NewsItem;
import com.trading.market.model.Quote;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.util.List;

/** Fundamental + news analyst: business quality, valuation, catalysts, news flow and event risk. */
@Component
public class FundamentalAnalystAgent {

    public static final String NAME = "FUNDAMENTAL_ANALYST";

    private final AgentRunner runner;

    public FundamentalAnalystAgent(AgentRunner runner) {
        this.runner = runner;
    }

    public AnalystView analyze(CycleContext ctx, String symbol, Fundamentals f, List<NewsItem> news, Quote q,
                               FundSnapshot.Holding holding, LocalDate today, String social) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's FUNDAMENTAL & NEWS ANALYST. For ONE stock, judge whether the business and the
                news flow support owning it over the next days to weeks: growth and profitability, valuation versus
                that growth, balance-sheet risk, analyst consensus, recent news and its likely price impact, upcoming
                catalysts, and event risk (especially an earnings date in the next couple of weeks — owning through
                earnings is a binary bet). Missing data is common: say what is missing instead of guessing. Do not
                comment on chart patterns; the technical analyst does that.

                JSON schema:
                {"stance":"BULLISH|NEUTRAL|BEARISH","score":-100..100,"conviction":0.0-1.0,
                 "valuation":"CHEAP|FAIR|RICH|UNKNOWN","quality":"HIGH|MEDIUM|LOW|UNKNOWN",
                 "earningsRisk":"NONE|LOW|HIGH","catalysts":["..."],"risks":["..."],
                 "newsTone":"POSITIVE|MIXED|NEGATIVE|NONE","socialRisk":"NONE|ELEVATED|HIGH",
                 "summary":"2-3 sentences a portfolio manager can act on"}
                """;
        StringBuilder user = new StringBuilder(Prompts.now()).append("\n");
        user.append("Symbol: ").append(symbol).append('\n');
        user.append("Status: ").append(holding == null ? "candidate (not held)"
                : "HELD — thesis: " + Prompts.truncate(holding.thesis(), 300)).append("\n\n");
        user.append("## Live quote\n").append(Prompts.quote(q)).append("\n\n");
        user.append("## Fundamentals\n").append(Prompts.fundamentals(f)).append("\n\n");
        user.append("## Recent news about this company (newest first)\n").append(Prompts.news(news)).append("\n\n");
        user.append("## Retail social attention\n").append(social == null ? "unavailable" : social)
                .append("\n(Sudden Reddit hype is a crowding/fragility risk, not a reason to own the stock.)");

        AgentRunner.AgentResult r = runner.run(ctx, symbol, LlmRequest.fast(NAME, system, user.toString()));
        return AnalystView.from(NAME, symbol, r);
    }
}
