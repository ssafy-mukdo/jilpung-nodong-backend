package com.ssafy.jilpungnodong.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

class IngestPropertiesTest {

    private static <T> T bind(String prefix, Class<T> type, Map<String, String> source) {
        return new Binder(new MapConfigurationPropertySource(source)).bindOrCreate(prefix, type);
    }

    @Test
    @DisplayName("아무 설정이 없어도 기본값으로 만들어지고, 적재는 꺼져 있다")
    void defaults() {
        IngestProperties properties = bind("ingest", IngestProperties.class, Map.of());

        assertThat(properties.enabled()).isFalse();
        assertThat(properties.dryRun()).isFalse();
        assertThat(properties.faqFile()).isNull();
        assertThat(properties.caseFile()).isNull();
        assertThat(properties.limit()).isNull();
        assertThat(properties.batchSize()).isEqualTo(20);
        assertThat(properties.batchDelay()).isEqualTo(Duration.ofMillis(500));
        assertThat(properties.rateLimitCooldown()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.rateLimitRetries()).isEqualTo(2);
        assertThat(properties.embeddingDimension()).isEqualTo(1536);
        assertThat(properties.caseSourceName()).isEqualTo("moel-labor-portal-ruling");
        assertThat(properties.searchQuery()).isNull();
        assertThat(properties.searchTopK()).isEqualTo(5);
    }

    @Test
    @DisplayName("실행 인자 형태의 값(경로, 기간, 개수)을 읽는다")
    void bindsValues() {
        // Map.of 는 10쌍까지만 받아서 Map.ofEntries 를 쓴다.
        IngestProperties properties = bind("ingest", IngestProperties.class, Map.ofEntries(
                Map.entry("ingest.enabled", "true"),
                Map.entry("ingest.faq-file", "/data/counsel_qa.csv"),
                Map.entry("ingest.case-file", "/data/rulings_qa.csv"),
                Map.entry("ingest.limit", "20"),
                Map.entry("ingest.dry-run", "true"),
                Map.entry("ingest.batch-size", "50"),
                Map.entry("ingest.batch-delay", "2s"),
                Map.entry("ingest.rate-limit-cooldown", "90s"),
                Map.entry("ingest.rate-limit-retries", "4"),
                Map.entry("ingest.search-query", "연차 휴가는 며칠인가요?"),
                Map.entry("ingest.search-top-k", "3")));

        assertThat(properties.enabled()).isTrue();
        assertThat(properties.faqFile()).isEqualTo(Path.of("/data/counsel_qa.csv"));
        assertThat(properties.caseFile()).isEqualTo(Path.of("/data/rulings_qa.csv"));
        assertThat(properties.limit()).isEqualTo(20);
        assertThat(properties.dryRun()).isTrue();
        assertThat(properties.batchSize()).isEqualTo(50);
        assertThat(properties.batchDelay()).isEqualTo(Duration.ofSeconds(2));
        assertThat(properties.rateLimitCooldown()).isEqualTo(Duration.ofSeconds(90));
        assertThat(properties.rateLimitRetries()).isEqualTo(4);
        assertThat(properties.searchQuery()).isEqualTo("연차 휴가는 며칠인가요?");
        assertThat(properties.searchTopK()).isEqualTo(3);
    }

    @Test
    @DisplayName("범위를 벗어난 값은 시작 단계에서 거부한다")
    void rejectsInvalidValues() {
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.limit", "0")))
                .hasStackTraceContaining("ingest.limit");
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.batch-size", "0")))
                .hasStackTraceContaining("ingest.batch-size");
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.batch-size", "101")))
                .hasStackTraceContaining("ingest.batch-size");
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.batch-delay", "-1s")))
                .hasStackTraceContaining("ingest.batch-delay");
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.rate-limit-cooldown", "-1s")))
                .hasStackTraceContaining("ingest.rate-limit-cooldown");
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.rate-limit-retries", "-1")))
                .hasStackTraceContaining("ingest.rate-limit-retries");
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.embedding-dimension", "0")))
                .hasStackTraceContaining("ingest.embedding-dimension");
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.case-source-name", " ")))
                .hasStackTraceContaining("ingest.case-source-name");
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.search-top-k", "0")))
                .hasStackTraceContaining("ingest.search-top-k");
        // HNSW ef_search 기본값(40)보다 큰 요청은 40건을 넘겨 돌려받을 수 없다.
        assertThatThrownBy(() -> bind("ingest", IngestProperties.class, Map.of("ingest.search-top-k", "41")))
                .hasStackTraceContaining("ingest.search-top-k");
    }

    @Test
    @DisplayName("경계값(batch-size 1/100, search-top-k 1/40, cooldown 0, retries 0)은 허용한다")
    void acceptsBoundaryValues() {
        IngestProperties min = bind("ingest", IngestProperties.class, Map.of(
                "ingest.batch-size", "1",
                "ingest.search-top-k", "1",
                "ingest.rate-limit-cooldown", "0s",
                "ingest.rate-limit-retries", "0"));
        IngestProperties max = bind("ingest", IngestProperties.class, Map.of(
                "ingest.batch-size", "100",
                "ingest.search-top-k", "40"));

        assertThat(min.batchSize()).isEqualTo(1);
        assertThat(min.searchTopK()).isEqualTo(1);
        assertThat(min.rateLimitCooldown()).isZero();
        assertThat(min.rateLimitRetries()).isZero();
        assertThat(max.batchSize()).isEqualTo(100);
        assertThat(max.searchTopK()).isEqualTo(40);
    }

    @Test
    @DisplayName("검색 임계값 기본값은 FAQ 0.80, 상담 사례 0.60")
    void searchDefaults() {
        SearchProperties properties = bind("search", SearchProperties.class, Map.of());

        assertThat(properties.faqSimilarityThreshold()).isEqualTo(0.80);
        assertThat(properties.caseSimilarityThreshold()).isEqualTo(0.60);
    }

    @Test
    @DisplayName("검색 임계값은 0 이상 1 이하만 허용한다")
    void searchRange() {
        SearchProperties properties = bind("search", SearchProperties.class, Map.of(
                "search.faq-similarity-threshold", "0.9",
                "search.case-similarity-threshold", "0"));
        assertThat(properties.faqSimilarityThreshold()).isEqualTo(0.9);
        assertThat(properties.caseSimilarityThreshold()).isZero();

        assertThatThrownBy(
                () -> bind("search", SearchProperties.class, Map.of("search.faq-similarity-threshold", "1.1"))
        ).hasStackTraceContaining("search.faq-similarity-threshold");
        assertThatThrownBy(
                () -> bind("search", SearchProperties.class, Map.of("search.case-similarity-threshold", "-0.1"))
        ).hasStackTraceContaining("search.case-similarity-threshold");
    }

    @Test
    @DisplayName("검색 임계값에 NaN 은 어떤 비교도 거짓이라 따로 걸러 낸다")
    void searchRejectsNaN() {
        assertThatThrownBy(() -> new SearchProperties(Double.NaN, 0.6))
                .hasMessageContaining("search.faq-similarity-threshold");
        assertThatThrownBy(() -> new SearchProperties(0.8, Double.NaN))
                .hasMessageContaining("search.case-similarity-threshold");
        assertThatThrownBy(
                () -> bind("search", SearchProperties.class, Map.of("search.faq-similarity-threshold", "NaN"))
        ).hasStackTraceContaining("search.faq-similarity-threshold");
    }
}
