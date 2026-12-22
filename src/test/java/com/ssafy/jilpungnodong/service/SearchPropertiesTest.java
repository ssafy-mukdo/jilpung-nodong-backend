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
    @DisplayName("설정이 없으면 기본 임계값(FAQ 0.80, 질의회시 0.60, search_cases 0.70)을 쓴다")
    void usesDefaults() {
        SearchProperties properties = bind(Map.of());

        assertThat(properties.faqSimilarityThreshold()).isEqualTo(0.80);
        assertThat(properties.caseSimilarityThreshold()).isEqualTo(0.60);
        assertThat(properties.counselCaseSimilarityThreshold()).isEqualTo(0.70);
    }

    @Test
    @DisplayName("설정한 임계값을 읽는다")
    void bindsValues() {
        SearchProperties properties = bind(Map.of(
                "search.faq-similarity-threshold",
                "0.7",
                "search.case-similarity-threshold",
                "0.5",
                "search.counsel-case-similarity-threshold",
                "0.65"
        ));

        assertThat(properties.faqSimilarityThreshold()).isEqualTo(0.7);
        assertThat(properties.caseSimilarityThreshold()).isEqualTo(0.5);
        assertThat(properties.counselCaseSimilarityThreshold()).isEqualTo(0.65);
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
        assertThatThrownBy(() -> bind(Map.of("search.counsel-case-similarity-threshold", "1.1")))
                .hasStackTraceContaining("search.counsel-case-similarity-threshold");
        assertThatThrownBy(() -> bind(Map.of("search.counsel-case-similarity-threshold", "-0.1")))
                .hasStackTraceContaining("search.counsel-case-similarity-threshold");
        assertThatThrownBy(() -> bind(Map.of("search.counsel-case-similarity-threshold", "NaN")))
                .hasStackTraceContaining("search.counsel-case-similarity-threshold");
    }

    @Test
    @DisplayName("0 과 1 은 경계로서 허용한다")
    void acceptsBoundaryValues() {
        // 바닥은 기준 이하여야 하므로 기준을 0 으로 낮출 때는 바닥도 0 으로 낮춘다.
        SearchProperties low = bind(Map.of(
                "search.counsel-case-similarity-threshold",
                "0",
                "search.counsel-case-similarity-floor",
                "0"
        ));
        SearchProperties high = bind(Map.of("search.counsel-case-similarity-threshold", "1"));

        assertThat(low.counselCaseSimilarityThreshold()).isEqualTo(0.0);
        assertThat(high.counselCaseSimilarityThreshold()).isEqualTo(1.0);
    }

    @Test
    @DisplayName("search_cases 바닥의 기본값은 0.60 이다")
    void usesCounselCaseSimilarityFloorDefault() {
        SearchProperties properties = bind(Map.of());

        assertThat(properties.counselCaseSimilarityFloor()).isEqualTo(0.60);
    }

    @Test
    @DisplayName("설정한 바닥을 읽고, 경계값(0, 기준과 같은 바닥)은 허용한다")
    void bindsCounselCaseSimilarityFloor() {
        SearchProperties low = bind(Map.of("search.counsel-case-similarity-floor", "0"));
        SearchProperties high = bind(Map.of("search.counsel-case-similarity-floor", "0.70"));

        assertThat(low.counselCaseSimilarityFloor()).isEqualTo(0.0);
        assertThat(high.counselCaseSimilarityFloor()).isEqualTo(0.70);
    }

    @Test
    @DisplayName("범위를 벗어난 바닥은 시작 단계에서 거부한다")
    void rejectsCounselCaseSimilarityFloorOutOfRange() {
        assertThatThrownBy(() -> bind(Map.of("search.counsel-case-similarity-floor", "-0.1")))
                .hasStackTraceContaining("search.counsel-case-similarity-floor는 0 이상 1 이하");
        assertThatThrownBy(() -> bind(Map.of("search.counsel-case-similarity-floor", "1.1")))
                .hasStackTraceContaining("search.counsel-case-similarity-floor는 0 이상 1 이하");
        assertThatThrownBy(() -> bind(Map.of("search.counsel-case-similarity-floor", "NaN")))
                .hasStackTraceContaining("search.counsel-case-similarity-floor는 0 이상 1 이하");
    }

    @Test
    @DisplayName("바닥이 search_cases 기준보다 크면 시작 단계에서 거부한다")
    void rejectsFloorAboveThreshold() {
        assertThatThrownBy(() -> bind(Map.of("search.counsel-case-similarity-floor", "0.71")))
                .hasStackTraceContaining("search.counsel-case-similarity-threshold 이하여야 합니다.");
    }

    private static SearchProperties bind(Map<String, String> values) {
        return new Binder(new MapConfigurationPropertySource(values))
                .bindOrCreate("search", SearchProperties.class);
    }
}
