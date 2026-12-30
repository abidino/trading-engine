package com.trading.llm;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.HashMap;
import java.util.Map;

/**
 * Binds {@code llm.*}.
 *
 * <pre>
 * llm:
 *   provider: deepseek            # deepseek | proxy | openai | mock
 *   max-concurrency: 4
 *   timeout-seconds: 240
 *   providers:
 *     deepseek:
 *       base-url: https://api.deepseek.com
 *       api-key: ...
 *       reasoning-model: deepseek-flash
 *       fast-model: deepseek-flash
 *       thinking-for-reasoning: true   # DeepSeek "thinking" param on REASONING calls
 *       json-mode: true                # send response_format=json_object
 *   pricing:                           # USD per 1M tokens, used only for the cost column
 *     deepseek-flash: { input: 0.15, output: 0.6 }
 * </pre>
 */
@Data
@ConfigurationProperties(prefix = "llm")
public class LlmProperties {

    private String provider = "mock";
    private int maxConcurrency = 4;
    private int timeoutSeconds = 240;
    private Map<String, Provider> providers = new HashMap<>();
    private Map<String, Price> pricing = new HashMap<>();

    @Data
    public static class Provider {
        private String baseUrl;
        private String apiKey;
        private String reasoningModel;
        private String fastModel;
        /** DeepSeek-specific: enable the "thinking" mode for REASONING-tier calls. */
        private boolean thinkingForReasoning = false;
        private String reasoningEffort;
        /** Send {@code response_format: json_object}. Off for proxies that do not support it. */
        private boolean jsonMode = false;
    }

    @Data
    public static class Price {
        private double input;
        private double output;
    }

    public Provider active() {
        Provider p = providers.get(provider);
        if (p == null) {
            throw new IllegalStateException("No llm.providers." + provider + " configuration");
        }
        return p;
    }

    /** Cost in USD for the given usage, 0 when the model has no configured price. */
    public double cost(String model, int promptTokens, int completionTokens) {
        Price price = model == null ? null : pricing.get(model);
        if (price == null && model != null) {
            // Providers may answer with a dated variant (e.g. deepseek-flash-1214): use the longest matching key.
            price = pricing.entrySet().stream()
                    .filter(e -> model.startsWith(e.getKey()))
                    .max(java.util.Comparator.comparingInt(e -> e.getKey().length()))
                    .map(java.util.Map.Entry::getValue).orElse(null);
        }
        if (price == null) {
            return 0.0;
        }
        return (promptTokens * price.getInput() + completionTokens * price.getOutput()) / 1_000_000.0;
    }
}
