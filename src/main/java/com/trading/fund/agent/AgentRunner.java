package com.trading.fund.agent;

import com.trading.fund.domain.AgentCall;
import com.trading.fund.repo.AgentCallRepository;
import com.trading.llm.JsonExtractor;
import com.trading.llm.LlmClient;
import com.trading.llm.LlmProperties;
import com.trading.llm.LlmRequest;
import com.trading.llm.LlmResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.UUID;

/**
 * Runs one agent call end to end: calls the LLM, parses the JSON answer (one repair retry when
 * the answer is not valid JSON), and persists an {@link AgentCall} row for every attempt —
 * successful or not — so every decision can be traced back to the exact prompt and answer.
 */
@Slf4j
@Component
public class AgentRunner {

    private final LlmClient llm;
    private final LlmProperties llmProperties;
    private final AgentCallRepository callRepository;
    private final ObjectMapper objectMapper;

    public AgentRunner(LlmClient llm, LlmProperties llmProperties,
                       AgentCallRepository callRepository, ObjectMapper objectMapper) {
        this.llm = llm;
        this.llmProperties = llmProperties;
        this.callRepository = callRepository;
        this.objectMapper = objectMapper;
    }

    /** Result of an agent call: the parsed JSON and the id of the persisted call row. */
    public record AgentResult(JsonNode json, UUID callId) {
    }

    public AgentResult run(CycleContext ctx, String symbol, LlmRequest request) {
        AgentAttempt first = attempt(ctx, symbol, request);
        if (first.json() != null) {
            return new AgentResult(first.json(), first.callId());
        }
        if (first.transportError()) {
            throw new AgentException(request.agent() + " call failed: " + first.error());
        }
        LlmRequest repair = new LlmRequest(request.agent(), request.tier(), request.systemPrompt(),
                request.userPrompt() + "\n\nIMPORTANT: your previous answer was not valid JSON. "
                        + "Reply with ONE valid JSON object only, matching the schema exactly. No prose, no markdown.",
                request.maxTokens(), request.temperature());
        AgentAttempt second = attempt(ctx, symbol, repair);
        if (second.json() != null) {
            return new AgentResult(second.json(), second.callId());
        }
        throw new AgentException(request.agent() + " returned unusable output: " + second.error());
    }

    private record AgentAttempt(JsonNode json, UUID callId, String error, boolean transportError) {
    }

    private AgentAttempt attempt(CycleContext ctx, String symbol, LlmRequest request) {
        AgentCall call = new AgentCall();
        call.setCycleId(ctx.cycleId());
        call.setAgent(request.agent());
        call.setSymbol(symbol);
        call.setProvider(llm.provider());
        call.setModel(llm.modelFor(request.tier()));
        call.setSystemPrompt(request.systemPrompt());
        call.setUserPrompt(request.userPrompt());
        call.setCreatedAt(Instant.now());

        LlmResponse response;
        try {
            response = llm.complete(request);
        } catch (Exception e) {
            call.setSuccess(false);
            call.setError(e.getMessage());
            callRepository.save(call);
            ctx.record(0, 0, 0);
            log.warn("{} {} LLM error: {}", request.agent(), symbol == null ? "" : symbol, e.getMessage());
            return new AgentAttempt(null, call.getId(), e.getMessage(), true);
        }

        double cost = llmProperties.cost(response.model(), response.promptTokens(), response.completionTokens());
        call.setModel(response.model());
        call.setResponse(response.content());
        call.setPromptTokens(response.promptTokens());
        call.setCompletionTokens(response.completionTokens());
        call.setLatencyMs(response.latencyMs());
        call.setCostUsd(BigDecimal.valueOf(cost).setScale(6, RoundingMode.HALF_UP));
        ctx.record(response.promptTokens(), response.completionTokens(), cost);

        JsonNode json = null;
        String error = null;
        try {
            JsonNode parsed = objectMapper.readTree(JsonExtractor.extractObject(response.content()));
            if (parsed != null && parsed.isObject()) {
                json = parsed;
            } else {
                error = "answer is not a JSON object";
            }
        } catch (Exception e) {
            error = "invalid JSON: " + e.getMessage();
        }
        call.setSuccess(json != null);
        call.setError(error);
        callRepository.save(call);
        return new AgentAttempt(json, call.getId(), error, false);
    }
}
