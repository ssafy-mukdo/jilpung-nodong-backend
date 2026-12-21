package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.FaqSearchResult;
import com.ssafy.jilpungnodong.mapper.FaqMapper;
import com.ssafy.jilpungnodong.support.EmbeddingFixtures;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.ai.embedding.EmbeddingModel;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FaqServiceTest {

    private final EmbeddingModel embeddingModel = mock(EmbeddingModel.class);
    private final FaqMapper mapper = mock(FaqMapper.class);
    private final FaqService service = new FaqService(embeddingModel, mapper, 3, 0.6);

    @Test
    void returnsActiveCandidatesAboveThresholdWithTheirSource() {
        float[] vector = new float[1536];
        vector[0] = 1;
        FaqMatch candidate = mock(FaqMatch.class);
        FaqMatch belowThreshold = mock(FaqMatch.class);
        when(candidate.getSimilarity()).thenReturn(0.6);
        when(candidate.getSourceKey()).thenReturn("C-1");
        when(candidate.getSourceUrl()).thenReturn("https://example.com/faq");
        when(belowThreshold.getSimilarity()).thenReturn(0.59);
        when(embeddingModel.embedForResponse(List.of("질문"))).thenReturn(EmbeddingFixtures.response(vector, 7));
        when(mapper.search(vector, 3, true)).thenReturn(List.of(candidate, belowThreshold));

        FaqSearchResult result = service.search(" 질문 ");

        assertThat(result.matches()).containsExactly(candidate);
        assertThat(result.matches().getFirst().getSourceKey()).isEqualTo("C-1");
        assertThat(result.matches().getFirst().getSourceUrl()).isEqualTo("https://example.com/faq");
        assertThat(result.embeddingTokens()).isEqualTo(7L);
    }

    @Test
    void leavesEmbeddingTokensNullWhenUsageIsNotReported() {
        float[] vector = new float[1536];
        vector[0] = 1;
        when(embeddingModel.embedForResponse(List.of("질문"))).thenReturn(EmbeddingFixtures.response(vector, null));
        when(mapper.search(vector, 3, true)).thenReturn(List.of());

        assertThat(service.search("질문").embeddingTokens()).isNull();
    }

    @Test
    void returnsEmptyListWhenNoCandidatesExist() {
        float[] vector = new float[1536];
        vector[0] = 1;
        when(embeddingModel.embedForResponse(List.of("질문"))).thenReturn(EmbeddingFixtures.response(vector, 7));
        when(mapper.search(vector, 3, true)).thenReturn(List.of());

        assertThat(service.search("질문").matches()).isEmpty();
    }

    @Test
    void rejectsBlankQuestionBeforeEmbedding() {
        assertThatThrownBy(() -> service.search(" ")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(embeddingModel, mapper);
    }

    @Test
    void rejectsWrongEmbeddingDimensionBeforeQueryingDatabase() {
        when(embeddingModel.embedForResponse(List.of("질문")))
                .thenReturn(EmbeddingFixtures.response(new float[2], 7));

        assertThatThrownBy(() -> service.search("질문")).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(mapper);
    }

    @Test
    void propagatesEmbeddingFailureInsteadOfReturningNoCandidates() {
        RuntimeException failure = new IllegalStateException("임베딩 호출 실패");
        when(embeddingModel.embedForResponse(List.of("질문"))).thenThrow(failure);

        assertThatThrownBy(() -> service.search("질문")).isSameAs(failure);
        verifyNoInteractions(mapper);
    }
}
