package com.ssafy.jilpungnodong.service.search;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.ingest.SearchProperties;
import com.ssafy.jilpungnodong.mapper.FaqMapper;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.ssafy.jilpungnodong.support.SearchMatchFixtures.faq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CounselCaseSearchServiceTest {

    private final QueryEmbeddingService embedding = mock(QueryEmbeddingService.class);
    private final FaqMapper faqMapper = mock(FaqMapper.class);
    private final CounselCaseSearchService service =
            new CounselCaseSearchService(embedding, faqMapper, new SearchProperties(0.80, 0.60));

    @Test
    @DisplayName("비활성 행까지 보도록 activeOnly=false 로 검색하고 임계값 미만은 버린다")
    void searchesAllRowsAndFiltersByThreshold() {
        float[] vector = {1f};
        when(embedding.embed("연차")).thenReturn(vector);
        FaqMatch high = faq(1L, "높음", "답", 0.91);
        FaqMatch edge = faq(2L, "경계", "답", 0.80);
        FaqMatch low = faq(3L, "낮음", "답", 0.79);
        when(faqMapper.search(vector, 5, false)).thenReturn(List.of(high, edge, low));

        List<FaqMatch> found = service.search("연차", 5);

        assertThat(found).containsExactly(high, edge);
        verify(faqMapper).search(vector, 5, false);
    }

    @Test
    @DisplayName("빈 질문이면 임베딩 단계에서 막혀 DB 를 조회하지 않는다")
    void blankQuestionSkipsDatabase() {
        when(embedding.embed(" ")).thenThrow(new IllegalArgumentException("비어 있음"));

        assertThatThrownBy(() -> service.search(" ", 3)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(faqMapper);
    }
}
