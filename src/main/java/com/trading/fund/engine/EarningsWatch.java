package com.trading.fund.engine;

import java.time.LocalDate;
import java.util.Locale;

/**
 * Which earnings reports land before the fund can act again in a regular session. A held position
 * that reports then can gap far past its stop, so the portfolio manager must decide explicitly
 * before the close whether to hold through the report, trim or sell.
 */
public final class EarningsWatch {

    private EarningsWatch() {
    }

    /**
     * @param date    the next report date (null when unknown)
     * @param hour    "bmo" (before the open), "amc" (after the close), "dmh" (during market hours) or null
     * @param today   today's New York date
     * @param nextDay the next trading day (null when unknown)
     */
    public static boolean decisionRequired(LocalDate date, String hour, LocalDate today, LocalDate nextDay) {
        if (date == null || date.isBefore(today)) {
            return false;
        }
        String h = hour == null ? "" : hour.toLowerCase(Locale.ROOT);
        if (date.equals(today)) {
            // A pre-open report already came out this morning; the open reaction is history.
            return !h.equals("bmo");
        }
        if (nextDay == null || date.isAfter(nextDay)) {
            return false;
        }
        // Reports on the next trading day: an after-the-close one can still be decided tomorrow.
        return !h.equals("amc");
    }

    /** Human-readable timing for prompts and the journal. */
    public static String describe(LocalDate date, String hour) {
        if (date == null) {
            return "unknown";
        }
        String h = hour == null ? "" : hour.toLowerCase(Locale.ROOT);
        return date + switch (h) {
            case "bmo" -> " (before the open)";
            case "amc" -> " (after the close)";
            case "dmh" -> " (during market hours)";
            default -> " (time not announced)";
        };
    }
}
