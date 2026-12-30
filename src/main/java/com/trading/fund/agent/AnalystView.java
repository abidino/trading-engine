package com.trading.fund.agent;

import tools.jackson.databind.JsonNode;

import java.util.UUID;

/**
 * Normalised verdict of an analyst agent. {@code payload} keeps the full JSON answer so the
 * portfolio manager sees every detail the analyst gave.
 */
public record AnalystView(
        String agent,
        String symbol,
        String stance,
        int score,
        double conviction,
        String summary,
        JsonNode payload,
        UUID callId) {

    static AnalystView from(String agent, String symbol, AgentRunner.AgentResult r) {
        JsonNode j = r.json();
        String stance = J.upper(j, "stance");
        if (stance == null || !(stance.equals("BULLISH") || stance.equals("NEUTRAL") || stance.equals("BEARISH"))) {
            stance = "NEUTRAL";
        }
        return new AnalystView(agent, symbol, stance,
                (int) J.clamp(J.dbl(j, "score"), -100, 100, 0),
                J.clamp(J.dbl(j, "conviction"), 0, 1, 0.5),
                J.str(j, "summary"), j, r.callId());
    }
}
