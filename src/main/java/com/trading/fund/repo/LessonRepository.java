package com.trading.fund.repo;

import com.trading.fund.domain.Lesson;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface LessonRepository extends JpaRepository<Lesson, UUID> {

    List<Lesson> findByActiveTrueOrderByCreatedAtDesc();

    List<Lesson> findAllByOrderByCreatedAtDesc();
}
