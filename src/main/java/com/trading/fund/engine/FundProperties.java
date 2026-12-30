package com.trading.fund.engine;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/** Binds {@code fund.*}: capital, schedule, execution model and the hard risk limits. */
@Data
@ConfigurationProperties(prefix = "fund")
public class FundProperties {

    private BigDecimal startingCash = new BigDecimal("1000");
    private String benchmark = "SPY";
    private String timezone = "America/New_York";

    private Scheduler scheduler = new Scheduler();
    private Execution execution = new Execution();
    private Risk risk = new Risk();
    private Scout scout = new Scout();
    private Analysis analysis = new Analysis();

    @Data
    public static class Scheduler {
        /** Run {@code tick()} from inside the app. External callers (GitHub Actions) can tick too. */
        private boolean internalEnabled = true;
        private long internalIntervalMs = 300_000;
        /** New York times of the full decision cycles on trading days. */
        private List<LocalTime> decisionSlots = new ArrayList<>(List.of(
                LocalTime.of(9, 45), LocalTime.of(12, 30), LocalTime.of(15, 15)));
        /** A missed slot may still start this long after its time (e.g. the app was asleep). */
        private int slotWindowMinutes = 90;
        private int riskCheckIntervalMinutes = 10;
        /** New York time of the pre-open check of the holdings; it may run until the open. */
        private LocalTime preOpenAt = LocalTime.of(8, 45);
        /** Daily close runs after this New York time on trading days. */
        private LocalTime dailyCloseAfter = LocalTime.of(16, 10);
        private boolean weeklyReviewEnabled = true;
    }

    @Data
    public static class Execution {
        /** Simulated slippage per fill, in basis points against us. */
        private int slippageBps = 5;
        /** When false, manual cycles also fill while the market is closed (local testing only). */
        private boolean requireMarketOpen = true;
        private BigDecimal minOrderUsd = new BigDecimal("5");
        /** Flat broker fee charged on every buy and every sell (Midas: 1.5 USD). */
        private BigDecimal commissionPerOrder = new BigDecimal("1.5");
        /** Buy + sell commission may be at most this share of a position, which sets the minimum order size. */
        private double maxRoundTripCommissionPct = 2.0;
        /** The gain at the take-profit level must be at least this multiple of the round-trip commission. */
        private double minTargetToCommissionRatio = 3.0;
    }

    @Data
    public static class Risk {
        private int maxPositions = 8;
        private double maxPositionPct = 20;
        private double minCashPct = 5;
        private int maxNewPositionsPerCycle = 3;
        private double maxSectorPct = 45;
        private double minStopPct = 2;
        private double maxStopPct = 15;
        private int earningsBlackoutDays = 3;
        private int reentryCooldownDays = 5;
        /** Fund drawdown from its peak at which new buy sizes are halved. */
        private double drawdownReducePct = 10;
        /** Fund drawdown from its peak at which no new buys are allowed. */
        private double drawdownHaltPct = 20;
        /** Today's loss versus the last close at which no new buys are allowed for the day. */
        private double dailyLossHaltPct = 4;
        private double trailingAtrMultiple = 2.0;
        private double minPrice = 5;
        private double minMarketCapMillions = 1000;
        private double minAvgDollarVolume = 20_000_000;
    }

    @Data
    public static class Scout {
        /** Ideas that survive the price/liquidity filter and get ranked by momentum. */
        private int maxIdeasToRank = 80;
        /** Top-ranked ideas shown to the scout LLM. */
        private int shortlistSize = 20;
        /** Candidates the scout may pick per day. */
        private int maxCandidates = 6;
    }

    @Data
    public static class Analysis {
        private int newsItems = 8;
        /** A held position moving this much intraday triggers an extra decision cycle. */
        private double eventMovePct = 6;
        private int maxEventCyclesPerDay = 2;
        /** Decisions are scored against the benchmark after this many calendar days. */
        private int evaluationHorizonDays = 7;
        /** How many active lessons are kept and shown to the agents. */
        private int maxActiveLessons = 8;
        /** News items per holding shown to the pre-open check. */
        private int preOpenNewsItems = 6;
    }
}
