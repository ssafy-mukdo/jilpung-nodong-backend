package com.ssafy.jilpungnodong.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingResponse;

class EmbeddingBatchClientTest {

    private static final IngestProperties PROPERTIES = new IngestProperties(
            true,
            null,
            null,
            null,
            false,
            20,
            java.time.Duration.ZERO,
            java.time.Duration.ZERO,
            2,
            3,
            "test-source",
            null,
            5
    );

    private final EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
    private final EmbeddingBatchClient client = new EmbeddingBatchClient(
            embeddingModel,
            PROPERTIES,
            "text-embedding-3-small"
    );

    @Test
    @DisplayName("응답의 index 로 요청 순서에 맞춰 벡터를 돌려준다")
    void ordersByIndex() {
        when(embeddingModel.embedForResponse(anyList())).thenReturn(new EmbeddingResponse(List.of(
                new Embedding(new float[]{2f, 2f, 2f}, 1),
                new Embedding(new float[]{1f, 1f, 1f}, 0))));

        List<float[]> vectors = client.embed(List.of("a", "b"));

        assertThat(vectors.get(0)).containsExactly(1f, 1f, 1f);
        assertThat(vectors.get(1)).containsExactly(2f, 2f, 2f);
        assertThat(client.modelName()).isEqualTo("text-embedding-3-small");
    }

    @Test
    @DisplayName("응답 개수가 요청과 다르면 예외")
    void countMismatch() {
        when(embeddingModel.embedForResponse(anyList())).thenReturn(new EmbeddingResponse(List.of(
                new Embedding(new float[]{1f, 1f, 1f}, 0))));

        assertThatThrownBy(() -> client.embed(List.of("a", "b")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("개수");
    }

    @Test
    @DisplayName("차원이 다르면 예외")
    void dimensionMismatch() {
        when(embeddingModel.embedForResponse(anyList())).thenReturn(new EmbeddingResponse(List.of(
                new Embedding(new float[]{1f, 1f}, 0))));

        assertThatThrownBy(() -> client.embed(List.of("a")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("차원");
    }

    @Test
    @DisplayName("index 가 중복되거나 범위를 벗어나면 예외")
    void invalidIndex() {
        when(embeddingModel.embedForResponse(anyList())).thenReturn(new EmbeddingResponse(List.of(
                new Embedding(new float[]{1f, 1f, 1f}, 0),
                new Embedding(new float[]{2f, 2f, 2f}, 0))));

        assertThatThrownBy(() -> client.embed(List.of("a", "b")))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("index");
    }
}
