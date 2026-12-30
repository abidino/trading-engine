package com.trading.fund.repo;

import com.trading.fund.domain.AgentCall;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface AgentCallRepository extends JpaRepository<AgentCall, UUID> {

    List<AgentCall> findByCycleIdOrderByCreatedAtAsc(UUID cycleId);

    @Query("select coalesce(sum(a.costUsd), 0) from AgentCall a")
    BigDecimal totalCost();

    @Query("select count(a) from AgentCall a")
    long totalCalls();

    @Query("select coalesce(sum(a.promptTokens + a.completionTokens), 0) from AgentCall a where a.createdAt >= ?1")
    long tokensSince(Instant since);
}
