package com.trading.fund.engine;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class EarningsWatchTest {

    private static final LocalDate WED = LocalDate.of(2027, 1, 6);
    private static final LocalDate THU = LocalDate.of(2027, 1, 7);
    private static final LocalDate FRI = LocalDate.of(2027, 1, 8);

    @Test
    void should_require_decision_for_report_after_todays_close() {
        assertThat(EarningsWatch.decisionRequired(WED, "amc", WED, THU)).isTrue();
        assertThat(EarningsWatch.decisionRequired(WED, null, WED, THU)).isTrue();
    }

    @Test
    void should_require_decision_for_report_before_or_during_next_session() {
        assertThat(EarningsWatch.decisionRequired(THU, "bmo", WED, THU)).isTrue();
        assertThat(EarningsWatch.decisionRequired(THU, "dmh", WED, THU)).isTrue();
        assertThat(EarningsWatch.decisionRequired(THU, null, WED, THU)).isTrue();
    }

    @Test
    void should_not_require_decision_when_it_can_still_wait() {
        assertThat(EarningsWatch.decisionRequired(WED, "bmo", WED, THU)).as("already reported this morning").isFalse();
        assertThat(EarningsWatch.decisionRequired(THU, "amc", WED, THU)).as("decide tomorrow before the close").isFalse();
        assertThat(EarningsWatch.decisionRequired(FRI, "bmo", WED, THU)).isFalse();
        assertThat(EarningsWatch.decisionRequired(null, null, WED, THU)).isFalse();
        assertThat(EarningsWatch.decisionRequired(THU, "bmo", WED, null)).isFalse();
    }

    @Test
    void should_describe_report_timing() {
        assertThat(EarningsWatch.describe(THU, "bmo")).isEqualTo("2027-01-07 (before the open)");
        assertThat(EarningsWatch.describe(null, null)).isEqualTo("unknown");
    }
}
