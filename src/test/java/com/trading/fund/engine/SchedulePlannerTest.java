package com.trading.fund.engine;

import com.trading.fund.domain.CycleType;
import com.trading.market.model.TradingDay;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class SchedulePlannerTest {

    private static final ZoneId NY = ZoneId.of("America/New_York");
    private static final LocalDate WED = LocalDate.of(2027, 1, 6);
    private static final TradingDay DAY = new TradingDay(WED, LocalTime.of(9, 30), LocalTime.of(16, 0));
    private final FundProperties.Scheduler cfg = new FundProperties.Scheduler();

    private Optional<SchedulePlanner.Plan> plan(LocalDate date, String time, TradingDay day, boolean open,
                                                Set<String> done, Instant lastRisk, boolean closeSinceWeekly) {
        ZonedDateTime now = ZonedDateTime.of(date, LocalTime.parse(time), NY);
        return SchedulePlanner.next(new SchedulePlanner.State(now, day, open, done, lastRisk, closeSinceWeekly), cfg);
    }

    @Test
    void should_run_morning_decision_with_scout_after_first_slot() {
        Optional<SchedulePlanner.Plan> p = plan(WED, "09:50", DAY, true, Set.of(), null, false);
        assertThat(p).isPresent();
        assertThat(p.get().type()).isEqualTo(CycleType.DECISION);
        assertThat(p.get().scout()).isTrue();
        assertThat(p.get().slotKey()).isEqualTo("2027-01-06/DECISION/09:45");
    }

    @Test
    void should_fall_back_to_risk_check_when_slot_already_done() {
        Optional<SchedulePlanner.Plan> p = plan(WED, "10:05", DAY, true, Set.of("2027-01-06/DECISION/09:45"), null, false);
        assertThat(p.get().type()).isEqualTo(CycleType.RISK_CHECK);
    }

    @Test
    void should_skip_risk_check_when_recent() {
        Instant fiveMinAgo = ZonedDateTime.of(WED, LocalTime.of(10, 0), NY).toInstant();
        Optional<SchedulePlanner.Plan> p = plan(WED, "10:05", DAY, true, Set.of("2027-01-06/DECISION/09:45"), fiveMinAgo, false);
        assertThat(p).isEmpty();
    }

    @Test
    void should_run_missed_midday_slot_within_window_but_not_old_morning_slot() {
        Optional<SchedulePlanner.Plan> p = plan(WED, "13:40", DAY, true, Set.of(), null, false);
        assertThat(p.get().slotKey()).isEqualTo("2027-01-06/DECISION/12:30");
        assertThat(p.get().scout()).isFalse();
    }

    @Test
    void should_run_daily_close_after_close_once() {
        assertThat(plan(WED, "16:20", DAY, false, Set.of(), null, false).get().type()).isEqualTo(CycleType.DAILY_CLOSE);
        assertThat(plan(WED, "16:20", DAY, false, Set.of("2027-01-06/DAILY_CLOSE"), null, false)).isEmpty();
    }

    @Test
    void should_do_nothing_on_market_holiday_midweek() {
        assertThat(plan(WED, "11:00", null, false, Set.of(), null, true)).isEmpty();
    }

    @Test
    void should_run_weekly_review_on_friday_after_close_or_weekend() {
        LocalDate fri = LocalDate.of(2027, 1, 8);
        TradingDay friday = new TradingDay(fri, LocalTime.of(9, 30), LocalTime.of(16, 0));
        Optional<SchedulePlanner.Plan> p = plan(fri, "16:40", friday, false, Set.of("2027-01-08/DAILY_CLOSE"), null, true);
        assertThat(p.get().type()).isEqualTo(CycleType.WEEKLY_REVIEW);

        Optional<SchedulePlanner.Plan> sat = plan(LocalDate.of(2027, 1, 9), "10:00", null, false, Set.of(), null, true);
        assertThat(sat.get().type()).isEqualTo(CycleType.WEEKLY_REVIEW);
        assertThat(plan(LocalDate.of(2027, 1, 9), "10:00", null, false, Set.of(sat.get().slotKey()), null, true)).isEmpty();
    }

    @Test
    void should_not_run_slots_after_early_close() {
        TradingDay halfDay = new TradingDay(WED, LocalTime.of(9, 30), LocalTime.of(13, 0));
        // 15:20, market closed (early close) -> no decision; daily close waits for 16:10
        assertThat(plan(WED, "15:20", halfDay, false, Set.of(), null, false)).isEmpty();
    }

    @Test
    void should_run_pre_open_check_once_between_pre_open_time_and_the_open() {
        Optional<SchedulePlanner.Plan> p = plan(WED, "08:50", DAY, false, Set.of(), null, false);
        assertThat(p.get().type()).isEqualTo(CycleType.PRE_OPEN);
        assertThat(p.get().slotKey()).isEqualTo("2027-01-06/PRE_OPEN");
        assertThat(plan(WED, "09:15", DAY, false, Set.of("2027-01-06/PRE_OPEN"), null, false)).isEmpty();
    }

    @Test
    void should_not_run_pre_open_check_too_early_after_the_open_or_on_a_holiday() {
        assertThat(plan(WED, "08:30", DAY, false, Set.of(), null, false)).isEmpty();
        Instant justChecked = ZonedDateTime.of(WED, LocalTime.of(9, 31), NY).toInstant();
        assertThat(plan(WED, "09:35", DAY, true, Set.of("2027-01-06/DECISION/09:45"), justChecked, false)).isEmpty();
        assertThat(plan(WED, "08:50", null, false, Set.of(), null, false)).isEmpty();
    }
}
