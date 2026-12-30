package com.trading.market;

import com.trading.market.model.IdeaHit;

import java.util.List;

/** Produces raw stock ideas for the scout (TradingView screens, Alpaca movers, ...). */
public interface IdeaSource {

    String name();

    List<IdeaHit> ideas();
}
