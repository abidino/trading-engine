package com.trading.llm;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JsonExtractorTest {

    @Test
    void should_strip_fences_and_prose() {
        assertThat(JsonExtractor.extractObject("```json\n{\"a\":1}\n```")).isEqualTo("{\"a\":1}");
        assertThat(JsonExtractor.extractObject("Here you go: {\"a\":{\"b\":2}} hope it helps")).isEqualTo("{\"a\":{\"b\":2}}");
        assertThat(JsonExtractor.extractObject(null)).isEmpty();
    }
}
