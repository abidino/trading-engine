package com.trading.fund.repo;

import com.trading.fund.domain.AnalystReport;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AnalystReportRepository extends JpaRepository<AnalystReport, UUID> {

    List<AnalystReport> findByCycleIdOrderByCreatedAtAsc(UUID cycleId);

    Optional<AnalystReport> findFirstBySymbolAndAgentAndCreatedAtAfterOrderByCreatedAtDesc(
            String symbol, String agent, Instant after);

    List<AnalystReport> findBySymbolOrderByCreatedAtDesc(String symbol);
}
