package com.ssafy.jilpungnodong.service;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SourceItemExtractorTest {

    private static final String ITEM_JSON = """
            {"type":"FAQ","id":1,"sourceName":"faq","sourceKey":"faq-1","title":"제목","question":"질문",\
            "answer":"답변","docNo":null,"answeredAt":null,"similarity":0.9}""";

    private static String escaped(String json) {
        return json.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    @Test
    @DisplayName("MCP 클라이언트가 돌려주는 content 배열(text 안에 JSON 문자열)에서 출처를 꺼낸다")
    void extractsFromWrappedContentArray() {
        // 실제 루프백에서 관찰한 모양: [{"text":"{\"items\":[...]}"}] (type 키는 없을 수도 있다)
        String text = escaped("{\"items\":[" + ITEM_JSON + "]}");
        String wrapped = "[{\"text\":\"" + text + "\"}]";
        String withType = "[{\"type\":\"text\",\"text\":\"" + text + "\"}]";

        for (String result : List.of(wrapped, withType)) {
            assertThat(SourceItemExtractor.extract(result)).singleElement().satisfies(item -> {
                assertThat(item.type()).isEqualTo("FAQ");
                assertThat(item.id()).isEqualTo(1L);
                assertThat(item.title()).isEqualTo("제목");
                assertThat(item.similarity()).isEqualTo(0.9);
            });
        }
    }

    @Test
    @DisplayName("포장 없이 SearchToolResult JSON 이 바로 와도 받는다")
    void extractsBareResult() {
        assertThat(SourceItemExtractor.extract("{\"items\":[" + ITEM_JSON + "]}")).hasSize(1);
    }

    @Test
    @DisplayName("similarityThreshold 가 함께 있는 새 모양에서도 출처를 꺼낸다(래핑과 맨몸 모두)")
    void extractsFromResultWithSimilarityThreshold() {
        String bare = "{\"items\":[" + ITEM_JSON + "],\"similarityThreshold\":0.7}";
        String wrapped = "[{\"text\":\"" + escaped(bare) + "\"}]";

        for (String result : List.of(bare, wrapped)) {
            assertThat(SourceItemExtractor.extract(result)).singleElement().satisfies(item -> {
                assertThat(item.id()).isEqualTo(1L);
                assertThat(item.similarity()).isEqualTo(0.9);
            });
        }
    }

    @Test
    @DisplayName("similarityThreshold 가 없는 예전 모양(맨몸과 래핑)도 출처를 꺼낸다")
    void extractsFromLegacyResultWithoutSimilarityThreshold() {
        String legacy = "{\"items\":[" + ITEM_JSON + "]}";
        String wrapped = "[{\"text\":\"" + escaped(legacy) + "\"}]";

        assertThat(SourceItemExtractor.extract(legacy)).hasSize(1);
        assertThat(SourceItemExtractor.extract(wrapped)).hasSize(1);
    }

    @Test
    @DisplayName("모르는 필드가 있어도 무시한다")
    void ignoresUnknownProperties() {
        String json = "{\"items\":[" + ITEM_JSON.replace("\"id\":1", "\"id\":1,\"extra\":true") + "],\"more\":1}";

        assertThat(SourceItemExtractor.extract(json)).hasSize(1);
    }

    @Test
    @DisplayName("해석할 수 없거나 비어 있으면 예외 없이 빈 목록이다")
    void tolerantOfGarbage() {
        assertThat(SourceItemExtractor.extract(null)).isEmpty();
        assertThat(SourceItemExtractor.extract("")).isEmpty();
        assertThat(SourceItemExtractor.extract("   ")).isEmpty();
        assertThat(SourceItemExtractor.extract("not json")).isEmpty();
        assertThat(SourceItemExtractor.extract("[{\"text\":\"not json\"}]")).isEmpty();
        assertThat(SourceItemExtractor.extract("{\"items\":\"문자열\"}")).isEmpty();
        assertThat(SourceItemExtractor.extract("42")).isEmpty();
        assertThat(SourceItemExtractor.extract("{\"items\":[]}")).isEmpty();
        assertThat(SourceItemExtractor.extract("{\"items\":[null]}")).isEmpty();
    }

    @Test
    @DisplayName("text 가 text 를 계속 품는 비정상 입력은 깊이 제한에서 멈춘다")
    void stopsAtDepthLimit() {
        String wrapped = "{\"items\":[" + ITEM_JSON + "]}";
        for (int i = 0; i < 6; i++) {
            wrapped = "{\"text\":\"" + escaped(wrapped) + "\"}";
        }

        assertThat(SourceItemExtractor.extract(wrapped)).isEmpty();
    }
}
