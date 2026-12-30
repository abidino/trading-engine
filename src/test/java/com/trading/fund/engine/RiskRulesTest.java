package com.trading.fund.engine;

import com.trading.fund.domain.TradeAction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class RiskRulesTest {

    private static final LocalDate TODAY = LocalDate.of(2027, 1, 6);

    private final FundProperties.Risk limits = new FundProperties.Risk();
    private final FundProperties.Execution execution = noCommission();
    private final RiskRules rules = new RiskRules(limits, execution);

    private static FundProperties.Execution noCommission() {
        FundProperties.Execution e = new FundProperties.Execution();
        e.setCommissionPerOrder(BigDecimal.ZERO);
        return e;
    }

    private static FundSnapshot fund(double cash, List<FundSnapshot.Holding> holdings, double drawdown) {
        BigDecimal invested = holdings.stream().map(FundSnapshot.Holding::marketValue).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal equity = BigDecimal.valueOf(cash).add(invested);
        return new FundSnapshot(new BigDecimal("1000"), BigDecimal.valueOf(cash), invested, equity, equity,
                drawdown, 0, holdings);
    }

    private static FundSnapshot.Holding holding(String s, double value, String sector) {
        return new FundSnapshot.Holding(s, BigDecimal.ONE, BigDecimal.valueOf(value), BigDecimal.valueOf(value),
                BigDecimal.valueOf(value), 0, 0, BigDecimal.valueOf(value * 0.9), null, sector, 3, "t");
    }

    private static RiskRules.Facts facts(Map<String, Double> prices) {
        return new RiskRules.Facts(prices, Map.of(), Map.of(), Map.of(), Set.of(), 0, TODAY);
    }

    private static RiskRules.Proposal buy(String s, double notional, Double stop, double conviction) {
        return new RiskRules.Proposal(s, TradeAction.BUY, BigDecimal.valueOf(notional), null,
                stop == null ? null : BigDecimal.valueOf(stop), null, conviction);
    }

    @Test
    void should_cap_buy_to_max_position_pct_of_equity() {
        List<RiskRules.Result> r = rules.apply(List.of(buy("AAA", 500, 90.0, 0.8)), fund(1000, List.of(), 0),
                facts(Map.of("AAA", 100.0)));
        assertThat(r.get(0).blocked()).isFalse();
        assertThat(r.get(0).notional()).isEqualByComparingTo("200.00");
        assertThat(r.get(0).notesText()).contains("capped to 20% of equity");
    }

    @Test
    void should_keep_minimum_cash_reserve() {
        List<RiskRules.Result> r = rules.apply(List.of(buy("AAA", 200, 90.0, 0.8)), fund(100, List.of(
                holding("X1", 200, "A"), holding("X2", 200, "B"), holding("X3", 200, "C"), holding("X4", 200, "D"),
                holding("X5", 100, "E")), 0), facts(Map.of("AAA", 100.0)));
        // equity 1000, min cash 5% = 50 -> budget 50
        assertThat(r.get(0).notional()).isEqualByComparingTo("50.00");
    }

    @Test
    void should_block_buy_inside_earnings_blackout() {
        RiskRules.Facts f = new RiskRules.Facts(Map.of("AAA", 100.0), Map.of(), Map.of(),
                Map.of("AAA", TODAY.plusDays(2)), Set.of(), 0, TODAY);
        List<RiskRules.Result> r = rules.apply(List.of(buy("AAA", 100, 90.0, 0.8)), fund(1000, List.of(), 0), f);
        assertThat(r.get(0).blocked()).isTrue();
        assertThat(r.get(0).notesText()).contains("earnings");
    }

    @Test
    void should_block_new_buys_at_drawdown_halt_and_halve_at_reduce_level() {
        List<RiskRules.Result> halted = rules.apply(List.of(buy("AAA", 100, 90.0, 0.8)),
                fund(1000, List.of(), 21), facts(Map.of("AAA", 100.0)));
        assertThat(halted.get(0).blocked()).isTrue();

        List<RiskRules.Result> reduced = rules.apply(List.of(buy("AAA", 100, 90.0, 0.8)),
                fund(1000, List.of(), 12), facts(Map.of("AAA", 100.0)));
        assertThat(reduced.get(0).notional()).isEqualByComparingTo("50.00");
    }

    @Test
    void should_limit_new_positions_per_cycle_by_conviction_order() {
        List<RiskRules.Proposal> buys = List.of(buy("A", 50, 90.0, 0.5), buy("B", 50, 90.0, 0.9),
                buy("C", 50, 90.0, 0.8), buy("D", 50, 90.0, 0.7));
        Map<String, Double> prices = new HashMap<>(Map.of("A", 100.0, "B", 100.0, "C", 100.0, "D", 100.0));
        List<RiskRules.Result> r = rules.apply(buys, fund(1000, List.of(), 0), facts(prices));
        Map<String, Boolean> blocked = new HashMap<>();
        r.forEach(x -> blocked.put(x.symbol(), x.blocked()));
        assertThat(blocked).containsEntry("B", false).containsEntry("C", false).containsEntry("D", false)
                .containsEntry("A", true);
    }

    @Test
    void should_fix_stop_that_is_too_tight_or_missing() {
        List<RiskRules.Result> tight = rules.apply(List.of(buy("AAA", 100, 99.5, 0.8)), fund(1000, List.of(), 0),
                facts(Map.of("AAA", 100.0)));
        assertThat(tight.get(0).stopLoss()).isEqualByComparingTo("98.0000");
        assertThat(tight.get(0).takeProfit()).isEqualByComparingTo("104.0000");

        List<RiskRules.Result> missing = rules.apply(List.of(buy("AAA", 100, null, 0.8)), fund(1000, List.of(), 0),
                facts(Map.of("AAA", 100.0)));
        assertThat(missing.get(0).stopLoss().doubleValue()).isBetween(85.0, 98.0);
    }

    @Test
    void should_block_sell_of_symbol_not_held_and_clamp_trim_fraction() {
        RiskRules.Proposal sell = new RiskRules.Proposal("ZZZ", TradeAction.SELL, null, null, null, null, 0.5);
        RiskRules.Proposal trim = new RiskRules.Proposal("X1", TradeAction.TRIM, null, 0.99, null, null, 0.5);
        List<RiskRules.Result> r = rules.apply(List.of(sell, trim), fund(800, List.of(holding("X1", 200, "A")), 0),
                facts(Map.of("ZZZ", 10.0, "X1", 200.0)));
        assertThat(r.get(0).blocked()).isTrue();
        assertThat(r.get(1).blocked()).isFalse();
        assertThat(r.get(1).sellFraction()).isEqualTo(0.9);
    }

    @Test
    void should_only_raise_stops_on_hold() {
        FundSnapshot f = fund(800, List.of(holding("X1", 200, "A")), 0); // current stop 180
        RiskRules.Proposal lower = new RiskRules.Proposal("X1", TradeAction.HOLD, null, null, BigDecimal.valueOf(170), null, 0.5);
        RiskRules.Proposal higher = new RiskRules.Proposal("X1", TradeAction.HOLD, null, null, BigDecimal.valueOf(190), null, 0.5);
        assertThat(rules.apply(List.of(lower), f, facts(Map.of("X1", 200.0))).get(0).stopLoss()).isNull();
        assertThat(rules.apply(List.of(higher), f, facts(Map.of("X1", 200.0))).get(0).stopLoss()).isEqualByComparingTo("190");
    }

    @Test
    void should_block_reentry_after_stop_out() {
        RiskRules.Facts f = new RiskRules.Facts(Map.of("AAA", 100.0), Map.of(), Map.of(), Map.of(), Set.of("AAA"), 0, TODAY);
        assertThat(rules.apply(List.of(buy("AAA", 100, 90.0, 0.8)), fund(1000, List.of(), 0), f).get(0).blocked()).isTrue();
    }

    // ------------------------------------------------------------------ commissions (Midas: 1.5 USD per order)

    private final RiskRules midas = new RiskRules(limits, new FundProperties.Execution());

    @Test
    void should_require_minimum_order_so_round_trip_commission_stays_within_two_percent() {
        assertThat(RiskRules.minimumOrder(new FundProperties.Execution())).isEqualTo(150.0);
        RiskRules.Result small = midas.apply(List.of(buy("AAA", 65, 92.0, 0.8)), fund(1000, List.of(), 0),
                facts(Map.of("AAA", 100.0))).get(0);
        assertThat(small.blocked()).isTrue();
        assertThat(small.notesText()).contains("below the 150.00 minimum");
        RiskRules.Result ok = midas.apply(List.of(buy("AAA", 160, 92.0, 0.8)), fund(1000, List.of(), 0),
                facts(Map.of("AAA", 100.0))).get(0);
        assertThat(ok.blocked()).isFalse();
    }

    @Test
    void should_block_buy_whose_target_does_not_cover_commissions() {
        // 160 USD at 100 with a target of 102: gain 3.20 < 3 x 3.00 round-trip commission.
        RiskRules.Proposal p = new RiskRules.Proposal("AAA", TradeAction.BUY, BigDecimal.valueOf(160), null,
                BigDecimal.valueOf(97), BigDecimal.valueOf(102), 0.8);
        RiskRules.Result r = midas.apply(List.of(p), fund(1000, List.of(), 0), facts(Map.of("AAA", 100.0))).get(0);
        assertThat(r.blocked()).isTrue();
        assertThat(r.notesText()).contains("does not cover");
    }

    @Test
    void should_turn_trim_of_small_position_into_full_sell() {
        RiskRules.Proposal trim = new RiskRules.Proposal("X1", TradeAction.TRIM, null, 0.5, null, null, 0.5);
        RiskRules.Result r = midas.apply(List.of(trim), fund(800, List.of(holding("X1", 200, "A")), 0),
                facts(Map.of("X1", 200.0))).get(0);
        assertThat(r.blocked()).isFalse();
        assertThat(r.sellFraction()).isEqualTo(1.0);
    }
}
