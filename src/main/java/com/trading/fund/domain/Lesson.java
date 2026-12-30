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

/** A lesson learned in a weekly review. Active lessons are injected into every agent prompt. */
@Getter
@Setter
@Entity
@Table(name = "lesson")
public class Lesson {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String body;

    private String category;

    @Column(nullable = false)
    private boolean active;

    @Column(name = "source_cycle_id")
    private UUID sourceCycleId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
