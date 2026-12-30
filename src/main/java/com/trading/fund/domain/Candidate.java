package com.trading.fund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** A stock the scout picked as a buy candidate for today's decision cycles. */
@Getter
@Setter
@Entity
@Table(name = "candidate")
public class Candidate {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private CandidateStatus status;

    private String sources;

    @Column(name = "scout_score")
    private Integer scoutScore;

    @Column(name = "scout_thesis")
    private String scoutThesis;

    /** JSON with the screening metrics the scout saw. */
    private String metrics;

    @Column(name = "first_seen_at", nullable = false)
    private Instant firstSeenAt;

    @Column(name = "last_scouted_at", nullable = false)
    private Instant lastScoutedAt;

    @Column(name = "cycle_id")
    private UUID cycleId;
}
