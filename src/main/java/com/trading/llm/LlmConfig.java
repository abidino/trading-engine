package com.trading.llm;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

/** Picks the LLM client from {@code llm.provider}. */
@Configuration
@EnableConfigurationProperties(LlmProperties.class)
public class LlmConfig {

    @Bean
    LlmClient llmClient(LlmProperties properties, ObjectMapper objectMapper) {
        if ("mock".equalsIgnoreCase(properties.getProvider())) {
            return new MockLlmClient();
        }
        return new OpenAiCompatibleLlmClient(properties.getProvider().toLowerCase(), properties, objectMapper);
    }
}
