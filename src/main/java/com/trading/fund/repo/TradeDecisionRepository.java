package com.trading.fund.repo;

import com.trading.fund.domain.TradeDecision;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface TradeDecisionRepository extends JpaRepository<TradeDecision, UUID> {

    List<TradeDecision> findByCycleIdOrderByCreatedAtAsc(UUID cycleId);

    List<TradeDecision> findByStatusOrderByCreatedAtAsc(com.trading.fund.domain.DecisionStatus status);

    List<TradeDecision> findByEvaluatedAtIsNullAndCreatedAtBefore(Instant before);

    List<TradeDecision> findByCreatedAtAfterOrderByCreatedAtAsc(Instant after);

    List<TradeDecision> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<TradeDecision> findBySymbolOrderByCreatedAtDesc(String symbol, Pageable pageable);
}
