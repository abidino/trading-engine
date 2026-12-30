package com.trading.llm;

/**
 * A single completion request to an LLM.
 *
 * @param agent       logical agent name (e.g. PORTFOLIO_MANAGER) — used for routing, logging and the mock client
 * @param tier        REASONING for decision-making calls, FAST for cheap summarisation/screening calls
 * @param systemPrompt role instructions
 * @param userPrompt  the data / question
 * @param maxTokens   output token cap
 * @param temperature sampling temperature (ignored by providers in thinking mode)
 */
public record LlmRequest(
        String agent,
        Tier tier,
        String systemPrompt,
        String userPrompt,
        int maxTokens,
        double temperature) {

    public enum Tier { REASONING, FAST }

    public static LlmRequest reasoning(String agent, String system, String user) {
        return new LlmRequest(agent, Tier.REASONING, system, user, 4000, 0.3);
    }

    public static LlmRequest fast(String agent, String system, String user) {
        return new LlmRequest(agent, Tier.FAST, system, user, 2000, 0.2);
    }
}
