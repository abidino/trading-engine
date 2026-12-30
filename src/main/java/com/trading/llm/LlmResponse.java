package com.trading.llm;

/** Result of an LLM call, with the usage numbers needed for cost tracking. */
public record LlmResponse(
        String content,
        String provider,
        String model,
        int promptTokens,
        int completionTokens,
        long latencyMs) {
}
