package com.trading.fund.repo;

import com.trading.fund.domain.FundPosition;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface FundPositionRepository extends JpaRepository<FundPosition, UUID> {

    Optional<FundPosition> findBySymbol(String symbol);

    List<FundPosition> findAllByOrderByOpenedAtAsc();
}
