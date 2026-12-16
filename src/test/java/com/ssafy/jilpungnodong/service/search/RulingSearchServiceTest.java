package com.ssafy.jilpungnodong.service.search;

import com.ssafy.jilpungnodong.dto.search.CaseMatch;
import com.ssafy.jilpungnodong.ingest.SearchProperties;
import com.ssafy.jilpungnodong.mapper.ConsultationCaseMapper;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static com.ssafy.jilpungnodong.support.SearchMatchFixtures.ruling;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RulingSearchServiceTest {

    private final QueryEmbeddingService embedding = mock(QueryEmbeddingService.class);
    private final ConsultationCaseMapper caseMapper = mock(ConsultationCaseMapper.class);
    private final RulingSearchService service =
            new RulingSearchService(embedding, caseMapper, new SearchProperties(0.80, 0.60));

    @Test
    @DisplayName("활성 행만 보도록 activeOnly=true 로 검색하고 임계값 미만은 버린다")
    void searchesActiveRowsAndFiltersByThreshold() {
        float[] vector = {1f};
        when(embedding.embed("해고")).thenReturn(vector);
        CaseMatch high = ruling(1L, "높음", "답", 0.75);
        CaseMatch edge = ruling(2L, "경계", "답", 0.60);
        CaseMatch low = ruling(3L, "낮음", "답", 0.59);
        when(caseMapper.search(vector, 3, true)).thenReturn(List.of(high, edge, low));

        List<CaseMatch> found = service.search("해고", 3);

        assertThat(found).containsExactly(high, edge);
        verify(caseMapper).search(vector, 3, true);
    }

    @Test
    @DisplayName("임계값을 넘는 행이 없으면 빈 목록이다")
    void noRowsAboveThreshold() {
        float[] vector = {1f};
        when(embedding.embed("해고")).thenReturn(vector);
        when(caseMapper.search(vector, 3, true)).thenReturn(List.of(ruling(9L, "낮음", "답", 0.10)));

        assertThat(service.search("해고", 3)).isEmpty();
    }
}
