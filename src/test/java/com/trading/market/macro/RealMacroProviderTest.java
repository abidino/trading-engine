package com.trading.market.macro;

import com.trading.market.model.MacroIndicator;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class RealMacroProviderTest {

    @Test
    void should_parse_fred_csv_skipping_holidays() {
        String csv = """
                observation_date,VIXCLS
                2026-12-17,17.0
                2026-12-18,16.5
                2026-12-19,16.1
                2026-12-22,15.9
                2026-12-23,15.0
                2026-12-24,14.82
                2026-12-25,
                2026-12-28,15.43
                """;
        MacroIndicator m = RealMacroProvider.parseFred("VIXCLS", "VIX", csv);
        assertThat(m.date()).isEqualTo(LocalDate.of(2026, 12, 28));
        assertThat(m.value()).isEqualTo(15.43);
        assertThat(m.previous()).isEqualTo(14.82);
        assertThat(m.weekAgo()).isEqualTo(16.5);
    }

    @Test
    void should_parse_fred_api_json_newest_first() {
        String json = """
                {"observations":[{"date":"2026-12-28","value":"4.85"},{"date":"2026-12-25","value":"."},
                 {"date":"2026-12-24","value":"4.80"}]}""";
        MacroIndicator m = RealMacroProvider.parseFredApi("DGS2", "2y", tools.jackson.databind.json.JsonMapper.builder().build().readTree(json));
        assertThat(m.value()).isEqualTo(4.85);
        assertThat(m.previous()).isEqualTo(4.80);
        assertThat(m.date()).isEqualTo(LocalDate.of(2026, 12, 28));
    }

    @Test
    void should_return_null_for_empty_csv() {
        assertThat(RealMacroProvider.parseFred("X", "x", "observation_date,X\n")).isNull();
    }

    @Test
    void should_mask_api_key_in_error_message() {
        String msg = "I/O error on GET request for \"https://api.stlouisfed.org/fred/series/observations?series_id=DGS2&api_key=abc123&file_type=json\"";
        assertThat(RealMacroProvider.maskApiKey(msg)).doesNotContain("abc123").contains("api_key=***&file_type=json");
        assertThat(RealMacroProvider.maskApiKey(null)).isNull();
    }
}
