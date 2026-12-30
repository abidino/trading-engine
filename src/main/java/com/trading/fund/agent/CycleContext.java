package com.trading.fund.agent;

import com.trading.fund.domain.CycleType;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.DoubleAdder;

/** Per-run state shared by the agents: the cycle id and running LLM usage counters. */
public final class CycleContext {

    private final UUID cycleId;
    private final CycleType type;
    private final AtomicInteger llmCalls = new AtomicInteger();
    private final AtomicLong promptTokens = new AtomicLong();
    private final AtomicLong completionTokens = new AtomicLong();
    private final DoubleAdder costUsd = new DoubleAdder();

    public CycleContext(UUID cycleId, CycleType type) {
        this.cycleId = cycleId;
        this.type = type;
    }

    public UUID cycleId() {
        return cycleId;
    }

    public CycleType type() {
        return type;
    }

    void record(int prompt, int completion, double cost) {
        llmCalls.incrementAndGet();
        promptTokens.addAndGet(prompt);
        completionTokens.addAndGet(completion);
        costUsd.add(cost);
    }

    public int llmCalls() {
        return llmCalls.get();
    }

    public long promptTokens() {
        return promptTokens.get();
    }

    public long completionTokens() {
        return completionTokens.get();
    }

    public double costUsd() {
        return costUsd.sum();
    }
}
