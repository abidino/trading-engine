package com.trading.fund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

/** Journal line for everything that is not an LLM call: rule decisions, stops, skips, data errors. */
@Getter
@Setter
@Entity
@Table(name = "fund_event")
public class FundEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "cycle_id")
    private UUID cycleId;

    /** INFO | WARN | ERROR */
    @Column(nullable = false)
    private String severity;

    @Column(name = "event_type", nullable = false)
    private String eventType;

    private String symbol;

    @Column(nullable = false)
    private String message;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
