package com.trading.market.model;

/** Retail social-media attention for a ticker (Reddit, via ApeWisdom) over the last 24 hours. */
public record SocialBuzz(String symbol, int rank, int mentions, int mentions24hAgo, int upvotes, Integer rank24hAgo) {

    public double mentionChangePct() {
        return mentions24hAgo <= 0 ? 0 : (mentions - mentions24hAgo) * 100.0 / mentions24hAgo;
    }
}
