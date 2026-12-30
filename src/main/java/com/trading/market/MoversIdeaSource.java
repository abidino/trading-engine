package com.trading.market;

import com.trading.market.model.IdeaHit;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Ideas from the market data provider's most-actives and top-gainers lists. */
@Slf4j
public class MoversIdeaSource implements IdeaSource {

    private final MarketDataProvider market;
    private final int top;

    public MoversIdeaSource(MarketDataProvider market, int top) {
        this.market = market;
        this.top = top;
    }

    @Override
    public String name() {
        return "movers";
    }

    @Override
    public List<IdeaHit> ideas() {
        Map<String, IdeaHit> out = new LinkedHashMap<>();
        try {
            market.mostActives(top).forEach(s -> out.putIfAbsent(s, new IdeaHit(s, "most-actives", Map.of())));
        } catch (Exception e) {
            log.warn("most-actives list failed: {}", e.getMessage());
        }
        try {
            market.topGainers(top).forEach(s -> out.putIfAbsent(s, new IdeaHit(s, "top-gainers", Map.of())));
        } catch (Exception e) {
            log.warn("top-gainers list failed: {}", e.getMessage());
        }
        return new ArrayList<>(out.values());
    }
}
