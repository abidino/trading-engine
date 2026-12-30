package com.trading.fund.repo;

import com.trading.fund.domain.Trade;
import com.trading.fund.domain.TradeReason;
import com.trading.fund.domain.TradeSide;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface TradeRepository extends JpaRepository<Trade, UUID> {

    List<Trade> findAllByOrderByExecutedAtDesc(Pageable pageable);

    List<Trade> findByCycleIdOrderByExecutedAtAsc(UUID cycleId);

    List<Trade> findByExecutedAtAfterOrderByExecutedAtAsc(Instant after);

    List<Trade> findBySymbolAndSideAndExecutedAtAfter(String symbol, TradeSide side, Instant after);

    List<Trade> findBySymbolAndReasonInAndExecutedAtAfter(String symbol, List<TradeReason> reasons, Instant after);

    @Query("select coalesce(sum(t.realizedPnl), 0) from Trade t where t.realizedPnl is not null")
    BigDecimal totalRealizedPnl();

    @Query("select coalesce(sum(t.commission), 0) from Trade t")
    BigDecimal totalCommission();
}
