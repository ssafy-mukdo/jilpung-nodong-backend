package com.ssafy.jilpungnodong.service.search;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class QueryEmbeddingServiceTest {

    private final EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
    private final QueryEmbeddingService service = new QueryEmbeddingService(embeddingModel);

    @Test
    @DisplayName("앞뒤 공백을 뗀 질문으로 임베딩을 만든다")
    void embedsStrippedQuestion() {
        float[] vector = {0.1f, 0.2f};
        when(embeddingModel.embed("연차 수당")).thenReturn(vector);

        assertThat(service.embed("  연차 수당 \n")).isSameAs(vector);
    }

    @Test
    @DisplayName("빈 질문은 임베딩 API 를 부르기 전에 거절한다")
    void rejectsBlank() {
        assertThatThrownBy(() -> service.embed("   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.embed(null)).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(embeddingModel);
    }

    @Test
    @DisplayName("임베딩 결과가 비어 있으면 오류로 본다")
    void rejectsEmptyVector() {
        when(embeddingModel.embed("질문")).thenReturn(new float[0]);

        assertThatThrownBy(() -> service.embed("질문")).isInstanceOf(IllegalStateException.class);
    }
}
