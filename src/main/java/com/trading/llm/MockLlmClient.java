package com.trading.llm;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic offline LLM for the {@code mock} provider (tests, UI work without API keys).
 * It reads the structured lines the agents put in their prompts and answers with plausible JSON:
 * the scout picks the first names, analysts are mildly bullish, the PM buys the top two candidates
 * and holds what it owns, risk and CIO approve.
 */
public class MockLlmClient implements LlmClient {

    private static final Pattern SCOUT_LINE = Pattern.compile("(?m)^- ([A-Z][A-Z0-9.\\-]*) \\|");
    private static final Pattern BRIEF = Pattern.compile("(?m)^### ([A-Z][A-Z0-9.\\-]*) \\((HELD|CANDIDATE)\\) last=([0-9.]+|-)");
    private static final Pattern ORDER = Pattern.compile("(?m)^ORDER ([A-Z][A-Z0-9.\\-]*) action=([A-Z]+)");
    private static final Pattern LAST = Pattern.compile("Last ([0-9.]+)");
    private static final Pattern HOLDING = Pattern.compile("(?m)^### HOLDING ([A-Z][A-Z0-9.\\-]*) ");
    private static final Pattern MAX_PICKS = Pattern.compile("Pick at most (\\d+)");

    @Override
    public String provider() {
        return "mock";
    }

    @Override
    public String modelFor(LlmRequest.Tier tier) {
        return tier == LlmRequest.Tier.REASONING ? "mock-reasoning" : "mock-fast";
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        String user = request.userPrompt();
        String content = switch (request.agent()) {
            case "SCOUT" -> scout(user);
            case "TECHNICAL_ANALYST" -> technical(user);
            case "FUNDAMENTAL_ANALYST" -> """
                    {"stance":"BULLISH","score":35,"conviction":0.6,"valuation":"FAIR","quality":"HIGH",
                     "earningsRisk":"LOW","catalysts":["steady growth"],"risks":["valuation"],"newsTone":"POSITIVE",
                     "summary":"Solid fundamentals and supportive news flow (mock)."}""";
            case "PORTFOLIO_MANAGER" -> portfolioManager(user);
            case "MACRO_ANALYST" -> """
                    {"regime":"RISK_ON","confidence":0.6,"summary":"Indices trend up with calm volatility (mock).",
                     "macroDrivers":["easing inflation"],"risks":["rate surprise"],"favoredSectors":["Technology"],
                     "avoidSectors":["Utilities"],"socialHeat":"Retail is crowding into chips (mock).",
                     "guidance":"Normal risk; prefer leaders on pullbacks (mock)."}""";
            case "RISK_MANAGER" -> verdicts(user, "APPROVE", "\"approvedNotionalUsd\":null,", "assessment");
            case "CIO" -> cio(request.systemPrompt(), user);
            case "PRE_OPEN" -> preOpen(user);
            default -> "{}";
        };
        return new LlmResponse(content, "mock", modelFor(request.tier()),
                Math.max(1, user.length() / 4), Math.max(1, content.length() / 4), 1);
    }

    private String scout(String user) {
        int max = 3;
        Matcher mm = MAX_PICKS.matcher(user);
        if (mm.find()) {
            max = Math.min(3, Integer.parseInt(mm.group(1)));
        }
        Set<String> symbols = new LinkedHashSet<>();
        Matcher m = SCOUT_LINE.matcher(user);
        while (m.find() && symbols.size() < max) {
            symbols.add(m.group(1));
        }
        List<String> picks = new ArrayList<>();
        int score = 80;
        for (String s : symbols) {
            picks.add(String.format(Locale.ROOT, "{\"symbol\":\"%s\",\"score\":%d,\"thesis\":\"Leader in an up-trend (mock).\"}", s, score));
            score -= 5;
        }
        return "{\"marketNotes\":\"Mock market notes.\",\"picks\":[" + String.join(",", picks) + "]}";
    }

    private String technical(String user) {
        double last = 100;
        Matcher m = LAST.matcher(user);
        if (m.find()) {
            last = Double.parseDouble(m.group(1));
        }
        return String.format(Locale.ROOT, """
                {"stance":"BULLISH","score":40,"conviction":0.6,"setup":"trend pullback",
                 "entryLow":%.2f,"entryHigh":%.2f,"stopLoss":%.2f,"takeProfit":%.2f,"horizonDays":10,
                 "signals":["price above EMA50"],"summary":"Constructive trend (mock)."}""",
                last * 0.98, last * 1.01, last * 0.93, last * 1.12);
    }

    private String portfolioManager(String user) {
        List<String> orders = new ArrayList<>();
        int buys = 0;
        Matcher m = BRIEF.matcher(user);
        while (m.find()) {
            String symbol = m.group(1);
            boolean held = "HELD".equals(m.group(2));
            if (held) {
                orders.add(String.format(Locale.ROOT,
                        "{\"symbol\":\"%s\",\"action\":\"HOLD\",\"conviction\":0.6,\"thesis\":\"Thesis intact (mock).\"}", symbol));
            } else if (buys < 2 && !"-".equals(m.group(3))) {
                double last = Double.parseDouble(m.group(3));
                // First buy at market; second as a resting limit 3% below the last price.
                String limit = buys == 0 ? "null" : String.format(Locale.ROOT, "%.2f", last * 0.97);
                orders.add(String.format(Locale.ROOT,
                        "{\"symbol\":\"%s\",\"action\":\"BUY\",\"notionalUsd\":150,\"limitPrice\":%s,\"stopLoss\":%.2f,"
                                + "\"takeProfit\":%.2f,\"conviction\":%.2f,\"thesis\":\"Trend continuation (mock).\"}",
                        symbol, limit, last * 0.90, last * 1.12, 0.7 - buys * 0.1));
                buys++;
            }
        }
        return "{\"marketView\":\"Constructive (mock).\",\"orders\":[" + String.join(",", orders) + "]}";
    }

    /** First holding: bad overnight news, sell at the open; the rest hold. */
    private String preOpen(String user) {
        List<String> plans = new ArrayList<>();
        Matcher m = HOLDING.matcher(user);
        while (m.find()) {
            plans.add(plans.isEmpty()
                    ? String.format(Locale.ROOT, "{\"symbol\":\"%s\",\"action\":\"SELL\",\"sellFraction\":null,\"newStop\":null,"
                            + "\"reason\":\"Guidance cut overnight breaks the thesis (mock).\"}", m.group(1))
                    : String.format(Locale.ROOT, "{\"symbol\":\"%s\",\"action\":\"HOLD\",\"reason\":\"No material news (mock).\"}", m.group(1)));
        }
        return "{\"summary\":\"Quiet night except one guidance cut (mock).\",\"plans\":[" + String.join(",", plans) + "]}";
    }

    private String cio(String system, String user) {
        if (system.contains("end-of-day note")) {
            return "{\"title\":\"Quiet day (mock)\",\"memo\":\"The fund tracked the market (mock).\"}";
        }
        if (system.contains("weekly post-mortem")) {
            return "{\"assessment\":\"Mock weekly review.\",\"lessons\":[{\"lesson\":\"Do not chase names far above their 20-day EMA (mock).\",\"category\":\"ENTRY\"}],\"retireLessonIds\":[]}";
        }
        return verdicts(user, "APPROVE", "", "memo");
    }

    private String verdicts(String user, String verdict, String extra, String textField) {
        List<String> items = new ArrayList<>();
        Matcher m = ORDER.matcher(user);
        while (m.find()) {
            items.add(String.format(Locale.ROOT, "{\"symbol\":\"%s\",\"verdict\":\"%s\",%s\"reason\":\"ok (mock)\"}",
                    m.group(1), verdict, extra));
        }
        return "{\"" + textField + "\":\"Mock " + textField + ".\",\"verdicts\":[" + String.join(",", items) + "]}";
    }
}
