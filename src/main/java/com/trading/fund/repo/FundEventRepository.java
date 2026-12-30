package com.trading.fund.repo;

import com.trading.fund.domain.FundEvent;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface FundEventRepository extends JpaRepository<FundEvent, UUID> {

    List<FundEvent> findByCycleIdOrderByCreatedAtAsc(UUID cycleId);

    List<FundEvent> findAllByOrderByCreatedAtDesc(Pageable pageable);
}
