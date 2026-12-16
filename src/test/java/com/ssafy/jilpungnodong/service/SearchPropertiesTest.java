package com.ssafy.jilpungnodong.service;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SearchPropertiesTest {

    @Test
    @DisplayName("설정이 없으면 임시 임계값(FAQ 0.80, 질의회시 0.60)을 쓴다")
    void usesDefaults() {
        SearchProperties properties = bind(Map.of());

        assertThat(properties.faqSimilarityThreshold()).isEqualTo(0.80);
        assertThat(properties.caseSimilarityThreshold()).isEqualTo(0.60);
    }

    @Test
    @DisplayName("설정한 임계값을 읽는다")
    void bindsValues() {
        SearchProperties properties = bind(Map.of(
                "search.faq-similarity-threshold",
                "0.7",
                "search.case-similarity-threshold",
                "0.5"
        ));

        assertThat(properties.faqSimilarityThreshold()).isEqualTo(0.7);
        assertThat(properties.caseSimilarityThreshold()).isEqualTo(0.5);
    }

    @Test
    @DisplayName("0 이상 1 이하를 벗어난 임계값은 시작 단계에서 거부한다")
    void rejectsOutOfRange() {
        assertThatThrownBy(() -> bind(Map.of("search.faq-similarity-threshold", "1.1")))
                .hasStackTraceContaining("search.faq-similarity-threshold");
        assertThatThrownBy(() -> bind(Map.of("search.case-similarity-threshold", "-0.1")))
                .hasStackTraceContaining("search.case-similarity-threshold");
        assertThatThrownBy(() -> bind(Map.of("search.faq-similarity-threshold", "NaN")))
                .hasStackTraceContaining("search.faq-similarity-threshold");
    }

    private static SearchProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("search", SearchProperties.class);
    }
}
