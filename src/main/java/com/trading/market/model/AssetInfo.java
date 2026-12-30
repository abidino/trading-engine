package com.trading.market.model;

public record AssetInfo(String symbol, String name, String exchange, boolean tradable, boolean fractionable) {
}
