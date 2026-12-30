package com.trading.market.tradingview;

import com.trading.market.MarketProperties;
import com.trading.market.model.IdeaHit;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class TradingViewIdeaSourceTest {

    @Test
    void should_convert_filter_values_to_numbers_columns_and_ranges() {
        assertThat(TradingViewIdeaSource.right("2000000000")).isEqualTo(2000000000L);
        assertThat(TradingViewIdeaSource.right("1.5")).isEqualTo(1.5);
        assertThat(TradingViewIdeaSource.right("SMA50")).isEqualTo("SMA50");
        assertThat(TradingViewIdeaSource.right("35,50")).isEqualTo(List.of(35L, 50L));
    }

    @Test
    void should_build_request_with_columns_filters_sort_and_range() {
        MarketProperties.Screen screen = new MarketProperties.Screen();
        screen.setName("t");
        screen.setSortBy("Perf.3M");
        screen.setLimit(10);
        MarketProperties.Filter f = new MarketProperties.Filter();
        f.setLeft("close");
        f.setOperation("greater");
        f.setRight("SMA50");
        screen.setFilters(List.of(f));
        Map<String, Object> body = TradingViewIdeaSource.request(screen);
        assertThat(body).containsEntry("range", List.of(0, 10))
                .containsEntry("sort", Map.of("sortBy", "Perf.3M", "sortOrder", "desc"));
        assertThat(body.get("filter")).isEqualTo(List.of(Map.of("left", "close", "operation", "greater", "right", "SMA50")));
    }

    @Test
    void should_parse_scanner_rows() {
        String json = """
                {"totalCount":2,"data":[
                 {"s":"NASDAQ:NTSK","d":["NTSK",41.49,2.1,16821446813.9,"Technology Services","Packaged Software",12.3,139.7,74.6,0.92,10000000,1804766400]},
                 {"s":"NYSE:bad","d":["",1,1,1,"x","y",1,1,1,1,1,null]}]}""";
        List<IdeaHit> hits = TradingViewIdeaSource.parse(JsonMapper.builder().build().readTree(json), "tradingview:t");
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).symbol()).isEqualTo("NTSK");
        assertThat(hits.get(0).attributes()).containsEntry("sector", "Technology Services")
                .containsEntry("exchange", "NASDAQ").containsEntry("nextEarnings", "2027-03-11");
    }
}
