package com.trading.fund.repo;

import com.trading.fund.domain.Candidate;
import com.trading.fund.domain.CandidateStatus;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CandidateRepository extends JpaRepository<Candidate, UUID> {

    Optional<Candidate> findBySymbol(String symbol);

    List<Candidate> findByStatusOrderByScoutScoreDesc(CandidateStatus status);

    List<Candidate> findAllByOrderByLastScoutedAtDesc();
}
