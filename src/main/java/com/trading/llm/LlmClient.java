package com.trading.llm;

/** The single gateway to the configured LLM provider. */
public interface LlmClient {

    LlmResponse complete(LlmRequest request);

    /** Provider key, e.g. deepseek / proxy / mock. */
    String provider();

    /** Model that would serve the given tier (for logging before the call happens). */
    String modelFor(LlmRequest.Tier tier);
}
