package com.trading.fund.repo;

import com.trading.fund.domain.NavSnapshot;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface NavSnapshotRepository extends JpaRepository<NavSnapshot, UUID> {

    Optional<NavSnapshot> findByAsOfDate(LocalDate date);

    List<NavSnapshot> findAllByOrderByAsOfDateAsc();
}
