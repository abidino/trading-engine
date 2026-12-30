package com.trading.llm;

import lombok.extern.slf4j.Slf4j;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;

/**
 * Client for any OpenAI-compatible {@code /chat/completions} endpoint: DeepSeek, OpenAI, or the
 * local Copilot proxy (which exposes Claude models). Provider-specific knobs (DeepSeek thinking
 * mode, JSON mode) come from {@link LlmProperties.Provider}.
 *
 * <p>A semaphore caps concurrent calls so parallel analyst work never floods the provider, and
 * transient failures (429, 5xx, network) are retried with backoff.</p>
 */
@Slf4j
public class OpenAiCompatibleLlmClient implements LlmClient {

    private static final int MAX_ATTEMPTS = 3;

    private final String providerKey;
    private final LlmProperties.Provider config;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;
    private final Semaphore permits;

    public OpenAiCompatibleLlmClient(String providerKey, LlmProperties properties, ObjectMapper objectMapper) {
        this.providerKey = providerKey;
        this.config = properties.active();
        this.objectMapper = objectMapper;
        this.permits = new Semaphore(Math.max(1, properties.getMaxConcurrency()));

        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(properties.getTimeoutSeconds()));

        RestClient.Builder builder = RestClient.builder()
                .requestFactory(factory)
                .baseUrl(config.getBaseUrl())
                .defaultHeader("Content-Type", "application/json");
        if (config.getApiKey() != null && !config.getApiKey().isBlank()) {
            builder.defaultHeader("Authorization", "Bearer " + config.getApiKey());
        }
        this.restClient = builder.build();
    }

    @Override
    public String provider() {
        return providerKey;
    }

    @Override
    public String modelFor(LlmRequest.Tier tier) {
        String model = tier == LlmRequest.Tier.REASONING ? config.getReasoningModel() : config.getFastModel();
        return model != null ? model : config.getReasoningModel();
    }

    @Override
    public LlmResponse complete(LlmRequest request) {
        String model = modelFor(request.tier());
        Map<String, Object> body = buildBody(request, model);

        long start = System.currentTimeMillis();
        try {
            permits.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("Interrupted while waiting for an LLM slot", e);
        }
        try {
            String raw = callWithRetry(body);
            JsonNode root = objectMapper.readTree(raw);
            String content = root.path("choices").path(0).path("message").path("content").asString("");
            JsonNode usage = root.path("usage");
            return new LlmResponse(
                    content,
                    providerKey,
                    root.path("model").asString(model),
                    usage.path("prompt_tokens").asInt(0),
                    usage.path("completion_tokens").asInt(0),
                    System.currentTimeMillis() - start);
        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            throw new LlmException(providerKey + " call failed: " + e.getMessage(), e);
        } finally {
            permits.release();
        }
    }

    private Map<String, Object> buildBody(LlmRequest request, String model) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        List<Map<String, String>> messages = new ArrayList<>();
        messages.add(Map.of("role", "system", "content", request.systemPrompt()));
        messages.add(Map.of("role", "user", "content", request.userPrompt()));
        body.put("messages", messages);
        body.put("max_tokens", request.maxTokens());
        body.put("stream", false);
        if (config.isJsonMode()) {
            body.put("response_format", Map.of("type", "json_object"));
        }
        boolean thinking = config.isThinkingForReasoning() && request.tier() == LlmRequest.Tier.REASONING;
        if ("deepseek".equals(providerKey)) {
            body.put("thinking", Map.of("type", thinking ? "enabled" : "disabled"));
            if (thinking && config.getReasoningEffort() != null && !config.getReasoningEffort().isBlank()) {
                body.put("reasoning_effort", config.getReasoningEffort());
            }
        }
        if (!thinking) {
            body.put("temperature", request.temperature());
        }
        return body;
    }

    private String callWithRetry(Map<String, Object> body) throws InterruptedException {
        RuntimeException last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                return restClient.post().uri("/chat/completions").body(body).retrieve().body(String.class);
            } catch (HttpClientErrorException.TooManyRequests | HttpServerErrorException | ResourceAccessException e) {
                last = e;
                long sleep = 2000L * attempt * attempt;
                log.warn("{} transient failure (attempt {}/{}): {} — retrying in {} ms",
                        providerKey, attempt, MAX_ATTEMPTS, e.getMessage(), sleep);
                Thread.sleep(sleep);
            } catch (HttpClientErrorException e) {
                throw new LlmException(providerKey + " rejected the request: " + e.getStatusCode()
                        + " " + e.getResponseBodyAsString(), e);
            }
        }
        throw new LlmException(providerKey + " failed after " + MAX_ATTEMPTS + " attempts: " + last.getMessage(), last);
    }
}
