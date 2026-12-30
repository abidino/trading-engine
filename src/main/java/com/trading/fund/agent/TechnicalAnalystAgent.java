package com.trading.fund.agent;

import com.trading.fund.engine.FundSnapshot;
import com.trading.llm.LlmRequest;
import com.trading.market.model.Bar;
import com.trading.market.model.Quote;
import com.trading.market.ta.Technicals;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Locale;

/** Technical analyst: reads indicators, levels and recent price action; proposes a setup with levels. */
@Component
public class TechnicalAnalystAgent {

    public static final String NAME = "TECHNICAL_ANALYST";

    private final AgentRunner runner;

    public TechnicalAnalystAgent(AgentRunner runner) {
        this.runner = runner;
    }

    public AnalystView analyze(CycleContext ctx, String symbol, Technicals t, Quote q, List<Bar> recentBars,
                               FundSnapshot.Holding holding, String regime) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's TECHNICAL ANALYST. Judge the price action of ONE stock for a swing trade of
                days to weeks: trend quality, momentum, where the price sits relative to support/resistance and moving
                averages, volume behaviour, extension (overbought) and volatility (ATR). Give concrete levels: a
                sensible entry zone, a protective stop below meaningful support (typically 1.5-3 ATR below entry), and a
                first target near resistance. If the stock is held, judge whether the technical picture still supports
                holding and where the stop should trail to. Use only the data given — do not invent levels.

                JSON schema:
                {"stance":"BULLISH|NEUTRAL|BEARISH","score":-100..100,"conviction":0.0-1.0,
                 "setup":"short label e.g. trend pullback, breakout, extended, breakdown, range",
                 "entryLow":number|null,"entryHigh":number|null,"stopLoss":number|null,"takeProfit":number|null,
                 "horizonDays":integer,"signals":["key observation", "..."],
                 "summary":"2-3 sentences a portfolio manager can act on"}
                """;
        StringBuilder user = new StringBuilder(Prompts.now()).append("\n");
        user.append("Symbol: ").append(symbol).append('\n');
        user.append("Status: ").append(holding == null ? "candidate (not held)" : String.format(Locale.ROOT,
                "HELD — avg cost %s, P/L %+.2f%%, current stop %s, target %s, held %d days",
                Prompts.n2(holding.avgCost()), holding.pnlPct(), Prompts.n2(holding.stopLoss()),
                Prompts.n2(holding.takeProfit()), holding.daysHeld())).append("\n\n");
        user.append("## Live quote\n").append(Prompts.quote(q)).append("\n\n");
        user.append("## Indicators (daily)\n").append(Prompts.technicals(t)).append("\n\n");
        user.append("## Last ").append(recentBars.size()).append(" daily bars (date open high low close volume)\n");
        for (Bar b : recentBars) {
            user.append(String.format(Locale.ROOT, "%s %.2f %.2f %.2f %.2f %s%n",
                    b.date(), b.open(), b.high(), b.low(), b.close(), Prompts.big(b.volume())));
        }
        user.append("\n## Market regime\n").append(regime);

        AgentRunner.AgentResult r = runner.run(ctx, symbol, LlmRequest.fast(NAME, system, user.toString()));
        return AnalystView.from(NAME, symbol, r);
    }
}
