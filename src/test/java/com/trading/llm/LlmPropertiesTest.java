package com.trading.llm;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class LlmPropertiesTest {

    private static LlmProperties withFlashPrice() {
        LlmProperties p = new LlmProperties();
        LlmProperties.Price price = new LlmProperties.Price();
        price.setInput(0.15);
        price.setOutput(0.6);
        p.getPricing().put("deepseek-flash", price);
        return p;
    }

    @Test
    void should_price_exact_and_dated_model_names() {
        LlmProperties p = withFlashPrice();
        assertThat(p.cost("deepseek-flash", 1_000_000, 1_000_000)).isCloseTo(0.75, within(1e-9));
        assertThat(p.cost("deepseek-flash-1214", 2_000_000, 0)).isCloseTo(0.30, within(1e-9));
    }

    @Test
    void should_return_zero_for_unknown_model() {
        assertThat(withFlashPrice().cost("claude-sonnet-5.5", 1_000_000, 1_000_000)).isZero();
        assertThat(withFlashPrice().cost(null, 10, 10)).isZero();
    }
}
