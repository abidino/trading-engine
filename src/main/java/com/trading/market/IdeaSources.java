package com.trading.market;

import java.util.List;

/** The configured idea sources, wrapped so Spring does not collect IdeaSource beans by type. */
public record IdeaSources(List<IdeaSource> all) {
}
