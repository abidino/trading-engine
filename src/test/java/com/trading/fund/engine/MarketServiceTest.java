package com.trading.fund.engine;

import com.trading.market.model.TradingDay;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.assertj.core.api.Assertions.assertThat;

class MarketServiceTest {

    private static final ZoneId NY = ZoneId.of("America/New_York");
    private static final LocalDate WED = LocalDate.of(2027, 1, 6);
    private static final TradingDay DAY = new TradingDay(WED, LocalTime.of(9, 30), LocalTime.of(16, 0));

    private static Instant at(String time) {
        return ZonedDateTime.of(WED, LocalTime.parse(time), NY).toInstant();
    }

    @Test
    void should_reject_pre_market_and_previous_day_prints_after_the_open() {
        assertThat(MarketService.regularSessionPrint(at("09:28"), DAY, at("09:31"))).isFalse();
        assertThat(MarketService.regularSessionPrint(at("09:28").minusSeconds(86_400), DAY, at("10:00"))).isFalse();
    }

    @Test
    void should_accept_prints_from_the_regular_session() {
        assertThat(MarketService.regularSessionPrint(at("09:30"), DAY, at("09:31"))).isTrue();
        assertThat(MarketService.regularSessionPrint(at("11:02"), DAY, at("11:05"))).isTrue();
    }

    @Test
    void should_not_judge_when_there_is_no_session_or_it_has_not_started() {
        assertThat(MarketService.regularSessionPrint(at("08:00"), null, at("10:00"))).isTrue();
        assertThat(MarketService.regularSessionPrint(at("08:00"), DAY, at("08:30"))).isTrue();
        assertThat(MarketService.regularSessionPrint(null, DAY, at("10:00"))).isTrue();
    }
}
