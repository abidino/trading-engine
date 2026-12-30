package com.trading.fund.repo;

import com.trading.fund.domain.CycleStatus;
import com.trading.fund.domain.CycleType;
import com.trading.fund.domain.FundCycle;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FundCycleRepository extends JpaRepository<FundCycle, UUID> {

    boolean existsBySlotKey(String slotKey);

    List<FundCycle> findByStatus(CycleStatus status);

    List<FundCycle> findAllByOrderByStartedAtDesc(Pageable pageable);

    List<FundCycle> findByTypeNotOrderByStartedAtDesc(CycleType type, Pageable pageable);

    Optional<FundCycle> findFirstByTypeOrderByStartedAtDesc(CycleType type);

    Optional<FundCycle> findFirstByTypeAndStatusOrderByStartedAtDesc(CycleType type, CycleStatus status);

    long countByTypeAndTriggerSourceAndStartedAtAfter(CycleType type, String triggerSource, Instant after);
}
