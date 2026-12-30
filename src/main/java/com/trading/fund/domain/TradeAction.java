package com.trading.fund.domain;

public enum TradeAction {
    BUY, ADD, TRIM, SELL, HOLD;

    public boolean isBuy() {
        return this == BUY || this == ADD;
    }

    public boolean isSell() {
        return this == SELL || this == TRIM;
    }
}
