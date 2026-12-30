package com.trading.fund.repo;

import com.trading.fund.domain.FundMemo;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface FundMemoRepository extends JpaRepository<FundMemo, UUID> {

    List<FundMemo> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<FundMemo> findByKindOrderByCreatedAtDesc(String kind, Pageable pageable);

    List<FundMemo> findByCycleId(UUID cycleId);
}
