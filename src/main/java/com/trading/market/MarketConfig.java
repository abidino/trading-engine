package com.trading.market;

import com.trading.market.alpaca.AlpacaMarketDataProvider;
import com.trading.market.finnhub.FinnhubFundamentalsProvider;
import com.trading.market.macro.RealMacroProvider;
import com.trading.market.tradingview.TradingViewIdeaSource;
import com.trading.market.mock.SyntheticMarket;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Wires market data from {@code market.provider}: {@code real} = Alpaca + Finnhub + TradingView + FRED + ApeWisdom,
 * {@code mock} = one {@link SyntheticMarket} serving every role offline.
 */
@Configuration
@EnableConfigurationProperties(MarketProperties.class)
public class MarketConfig {

    @Configuration
    @ConditionalOnProperty(name = "market.provider", havingValue = "mock")
    static class Mock {

        @Bean
        SyntheticMarket syntheticMarket() {
            return new SyntheticMarket();
        }

        // SyntheticMarket is itself the MarketDataProvider, FundamentalsProvider and MacroProvider bean.

        @Bean
        IdeaSources ideaSources(SyntheticMarket syntheticMarket) {
            return new IdeaSources(List.of(syntheticMarket));
        }
    }

    @Configuration
    @ConditionalOnProperty(name = "market.provider", havingValue = "real", matchIfMissing = true)
    static class Real {

        @Bean
        MarketDataProvider marketDataProvider(MarketProperties properties, ObjectMapper objectMapper) {
            return new AlpacaMarketDataProvider(properties, objectMapper);
        }

        @Bean
        FundamentalsProvider fundamentalsProvider(MarketProperties properties, ObjectMapper objectMapper) {
            return new FinnhubFundamentalsProvider(properties, objectMapper);
        }

        @Bean
        IdeaSources ideaSources(MarketProperties properties, MarketDataProvider market, ObjectMapper objectMapper) {
            return new IdeaSources(List.of(new TradingViewIdeaSource(properties, objectMapper),
                    new MoversIdeaSource(market, 30)));
        }

        @Bean
        MacroProvider macroProvider(MarketProperties properties, MarketDataProvider market, ObjectMapper objectMapper) {
            return new RealMacroProvider(properties, market, objectMapper);
        }
    }
}
