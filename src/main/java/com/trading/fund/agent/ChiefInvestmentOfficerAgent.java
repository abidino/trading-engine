package com.trading.fund.agent;

import com.trading.fund.domain.Lesson;
import com.trading.fund.engine.FundSnapshot;
import com.trading.llm.LlmRequest;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * CIO (the manager): gives the final sign-off on each cycle's orders and writes the cycle memo,
 * writes the end-of-day memo, and runs the weekly post-mortem that turns results into lessons.
 */
@Component
public class ChiefInvestmentOfficerAgent {

    public static final String NAME = "CIO";

    private final AgentRunner runner;

    public ChiefInvestmentOfficerAgent(AgentRunner runner) {
        this.runner = runner;
    }

    public record SignOff(String memo, Map<String, String[]> verdicts, UUID callId) {
        /** verdicts: symbol -> {APPROVE|VETO, reason} */
        public boolean approved(String symbol) {
            String[] v = verdicts.get(symbol);
            return v == null || !"VETO".equals(v[0]);
        }

        public String reason(String symbol) {
            String[] v = verdicts.get(symbol);
            return v == null ? "no explicit verdict (approved by default)" : v[1];
        }
    }

    public record Memo(String title, String body, UUID callId) {
    }

    public record NewLesson(String body, String category) {
    }

    public record Review(String assessment, List<NewLesson> lessons, List<String> retireLessonIds, UUID callId) {
    }

    /** Final sign-off. {@code ordersText} lists each order with its PM thesis and risk verdict. */
    public SignOff signOff(CycleContext ctx, String cycleLabel, FundSnapshot fund, String regime, String pmView,
                           String riskAssessment, String ordersText, List<Lesson> lessons) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's CIO (manager). The portfolio manager proposed, hard rules and the risk manager
                reviewed, and now you give the final word. A buy with a limit price is a resting order that only fills
                if the price pulls back to that level — judge it at that price, not at today's price. Veto only for a
                clear reason: the order contradicts the
                fund's lessons, the thesis is weak or inconsistent with the analysts, or the book after the orders does
                not fit the regime. Then write a short cycle memo for the investors: what the team did and why, what it
                is watching next.

                JSON schema:
                {"verdicts":[{"symbol":"TICKER","verdict":"APPROVE|VETO","reason":"..."}],
                 "memo":"4-8 sentences"}
                """;
        String user = Prompts.now() + "\nCycle: " + cycleLabel + "\n\n"
                + "## Market regime\n" + regime + "\n\n"
                + "## Fund\n" + Prompts.fund(fund) + "\n\n"
                + "## Portfolio manager's view\n" + (pmView == null ? "-" : pmView) + "\n\n"
                + "## Risk manager's assessment\n" + (riskAssessment == null ? "-" : riskAssessment) + "\n\n"
                + "## Lessons from past weekly reviews\n" + Prompts.lessons(lessons) + "\n\n"
                + "## Orders awaiting sign-off\n" + (ordersText.isBlank() ? "None — the team proposes no trades this cycle." : ordersText);

        AgentRunner.AgentResult r = runner.run(ctx, null, LlmRequest.fast(NAME, system, user));
        Map<String, String[]> verdicts = new HashMap<>();
        for (JsonNode v : r.json().path("verdicts")) {
            String symbol = J.upper(v, "symbol");
            String verdict = J.upper(v, "verdict");
            if (symbol != null && verdict != null) {
                verdicts.putIfAbsent(symbol, new String[]{"VETO".equals(verdict) ? "VETO" : "APPROVE",
                        J.str(v, "reason")});
            }
        }
        return new SignOff(J.str(r.json(), "memo"), verdicts, r.callId());
    }

    /** End-of-day memo. */
    public Memo dailyMemo(CycleContext ctx, String dayReport) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's CIO writing the end-of-day note. Using only the facts given, explain how the
                fund did today versus the benchmark, which decisions and positions drove it, what went well or badly,
                and what the team should watch tomorrow. Be candid; do not invent numbers.

                JSON schema: {"title":"short headline","memo":"6-12 sentences"}
                """;
        AgentRunner.AgentResult r = runner.run(ctx, null, LlmRequest.fast(NAME, system, Prompts.now() + "\n" + dayReport));
        String title = J.str(r.json(), "title");
        String memo = J.str(r.json(), "memo");
        return new Memo(title == null ? "Daily note" : title, memo == null ? "" : memo, r.callId());
    }

    /** Weekly post-mortem: measured outcomes in, lessons out. */
    public Review weeklyReview(CycleContext ctx, String weekReport, int maxActiveLessons) {
        String system = Prompts.MANDATE + """

                ROLE: You are the fund's CIO running the weekly post-mortem. You get every decision of the period with
                its measured outcome versus the benchmark, every trade, the equity curve and the lessons currently in
                force (with ids). Find what is systematically working or failing — stock selection, entry timing,
                sizing, stop placement, exits, regime reading — and write short, concrete, testable lessons the team
                will read before every decision (e.g. "Do not buy names more than 15% above their 20-day EMA; 4 of 5
                such entries hit their stop"). Base lessons on evidence in the report, not on generic trading advice.
                Retire lessons the evidence contradicts or that are superseded.
                """ + "Keep at most " + maxActiveLessons + " lessons active in total.\n" + """

                JSON schema:
                {"assessment":"one paragraph on the period's performance and its causes",
                 "lessons":[{"lesson":"...","category":"SELECTION|ENTRY|EXIT|SIZING|RISK|REGIME|PROCESS"}],
                 "retireLessonIds":["uuid", "..."]}
                """;
        AgentRunner.AgentResult r = runner.run(ctx, null, LlmRequest.reasoning(NAME, system, Prompts.now() + "\n" + weekReport));
        List<NewLesson> lessons = new ArrayList<>();
        for (JsonNode l : r.json().path("lessons")) {
            String body = J.str(l, "lesson");
            if (body != null) {
                lessons.add(new NewLesson(body, J.upper(l, "category")));
            }
        }
        return new Review(J.str(r.json(), "assessment"), lessons, J.strings(r.json(), "retireLessonIds"), r.callId());
    }
}
