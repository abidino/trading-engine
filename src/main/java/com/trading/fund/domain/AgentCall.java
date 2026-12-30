package com.trading.fund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Full record of one LLM call by one agent: prompts, answer, usage and cost. */
@Getter
@Setter
@Entity
@Table(name = "agent_call")
public class AgentCall {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "cycle_id")
    private UUID cycleId;

    @Column(nullable = false)
    private String agent;

    private String symbol;
    private String provider;
    private String model;

    @Column(name = "system_prompt")
    private String systemPrompt;

    @Column(name = "user_prompt")
    private String userPrompt;

    private String response;

    @Column(nullable = false)
    private boolean success;

    private String error;

    @Column(name = "prompt_tokens", nullable = false)
    private int promptTokens;

    @Column(name = "completion_tokens", nullable = false)
    private int completionTokens;

    @Column(name = "cost_usd", nullable = false)
    private BigDecimal costUsd = BigDecimal.ZERO;

    @Column(name = "latency_ms", nullable = false)
    private long latencyMs;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
