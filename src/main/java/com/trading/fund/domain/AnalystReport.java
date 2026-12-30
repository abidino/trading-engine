package com.trading.fund.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Structured verdict of an analyst agent on one symbol. {@code payload} is the full JSON answer. */
@Getter
@Setter
@Entity
@Table(name = "analyst_report")
public class AnalystReport {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "cycle_id", nullable = false)
    private UUID cycleId;

    @Column(name = "agent_call_id")
    private UUID agentCallId;

    @Column(nullable = false)
    private String agent;

    @Column(nullable = false)
    private String symbol;

    private String stance;
    private Integer score;
    private BigDecimal conviction;
    private String summary;
    private String payload;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
