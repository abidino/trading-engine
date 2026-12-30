package com.trading.fund.engine;

import com.trading.fund.domain.CycleType;
import com.trading.market.model.TradingDay;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.temporal.IsoFields;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Decides what the fund should do at a given moment. Pure logic so the schedule is testable:
 * the orchestrator just feeds it the clock, the calendar and what already ran.
 *
 * <p>Priority: the pre-open check (between {@code preOpenAt} and the open), a due decision slot, then the
 * daily close, then the weekly review, then a risk check.
 * A decision slot that was missed (the app was asleep) still runs within {@code slotWindowMinutes};
 * older missed slots are skipped rather than replayed.</p>
 */
public final class SchedulePlanner {

    private SchedulePlanner() {
    }

    public record Plan(CycleType type, String slotKey, boolean scout, String label) {
    }

    public record State(
            ZonedDateTime now,
            TradingDay today,
            boolean marketOpen,
            Set<String> doneSlotKeys,
            Instant lastRiskCheck,
            boolean dailyCloseSinceLastWeekly) {
    }

    public static Optional<Plan> next(State s, FundProperties.Scheduler cfg) {
        LocalTime time = s.now().toLocalTime();
        if (s.today() != null && !s.marketOpen() && cfg.getPreOpenAt() != null
                && !time.isBefore(cfg.getPreOpenAt()) && time.isBefore(s.today().open())) {
            String key = preOpenKey(s.now());
            if (!s.doneSlotKeys().contains(key)) {
                return Optional.of(new Plan(CycleType.PRE_OPEN, key, false, s.now().toLocalDate() + " pre-open check"));
            }
        }
        if (s.today() != null) {
            if (s.marketOpen()) {
                List<LocalTime> slots = cfg.getDecisionSlots().stream().sorted().toList();
                for (int i = slots.size() - 1; i >= 0; i--) {
                    LocalTime slot = slots.get(i);
                    boolean inWindow = !time.isBefore(slot) && time.isBefore(slot.plusMinutes(cfg.getSlotWindowMinutes()));
                    if (inWindow && !slot.isBefore(s.today().open())) {
                        String key = decisionKey(s.now(), slot);
                        if (!s.doneSlotKeys().contains(key)) {
                            String label = String.format("%s %s ET %s decision cycle", s.now().toLocalDate(), slot,
                                    i == 0 ? "morning" : (i == slots.size() - 1 ? "pre-close" : "midday"));
                            return Optional.of(new Plan(CycleType.DECISION, key, i == 0, label));
                        }
                        break;
                    }
                }
            }
            LocalTime closeAfter = later(cfg.getDailyCloseAfter(), s.today().close().plusMinutes(10));
            String closeKey = dailyCloseKey(s.now());
            if (!time.isBefore(closeAfter) && !s.doneSlotKeys().contains(closeKey)) {
                return Optional.of(new Plan(CycleType.DAILY_CLOSE, closeKey, false, s.now().toLocalDate() + " daily close"));
            }
        }
        if (cfg.isWeeklyReviewEnabled() && s.dailyCloseSinceLastWeekly()) {
            String weekKey = weeklyKey(s.now());
            DayOfWeek dow = s.now().getDayOfWeek();
            boolean fridayClosed = dow == DayOfWeek.FRIDAY && s.doneSlotKeys().contains(dailyCloseKey(s.now()));
            boolean weekend = dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY;
            if ((fridayClosed || weekend) && !s.doneSlotKeys().contains(weekKey)) {
                return Optional.of(new Plan(CycleType.WEEKLY_REVIEW, weekKey, false, "Weekly review " + weekKey));
            }
        }
        if (s.today() != null && s.marketOpen()) {
            boolean due = s.lastRiskCheck() == null
                    || Duration.between(s.lastRiskCheck(), s.now().toInstant()).toMinutes() >= cfg.getRiskCheckIntervalMinutes();
            if (due) {
                return Optional.of(new Plan(CycleType.RISK_CHECK, null, false, "risk check"));
            }
        }
        return Optional.empty();
    }

    public static String decisionKey(ZonedDateTime now, LocalTime slot) {
        return now.toLocalDate() + "/DECISION/" + slot;
    }

    public static String preOpenKey(ZonedDateTime now) {
        return now.toLocalDate() + "/PRE_OPEN";
    }

    public static String dailyCloseKey(ZonedDateTime now) {
        return now.toLocalDate() + "/DAILY_CLOSE";
    }

    public static String weeklyKey(ZonedDateTime now) {
        return now.get(IsoFields.WEEK_BASED_YEAR) + "-W" + now.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR) + "/WEEKLY_REVIEW";
    }

    private static LocalTime later(LocalTime a, LocalTime b) {
        return a.isAfter(b) ? a : b;
    }
}
