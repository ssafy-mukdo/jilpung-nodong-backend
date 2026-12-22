package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.CaseMatch;
import com.ssafy.jilpungnodong.mapper.ConsultationCaseMapper;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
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
    // 세 값을 서로 다르게 둔다. search_rulings 는 case(0.60)만 쓰고 faq(0.80)와 counselCase(0.01)는 쓰지 않는다.
    private final RulingSearchService service =
            new RulingSearchService(embedding, caseMapper, new SearchProperties(0.80, 0.60, 0.01, 0.0));

    private final float[] vector = {1f};

    @BeforeEach
    void stubEmbedding() {
        when(embedding.embed("해고")).thenReturn(vector);
    }

    @Test
    @DisplayName("활성 행만 보도록 activeOnly=true 로 검색한다")
    void searchesActiveRowsOnly() {
        when(caseMapper.search(vector, 3, true)).thenReturn(List.of());

        service.search("해고", 3);

        verify(caseMapper).search(vector, 3, true);
    }

    @Test
    @DisplayName("기준 이상이 3건 이상이면 기준 이상인 행만 돌려준다")
    void returnsOnlyRowsMeetingThresholdWhenAtLeastThreeMeetIt() {
        CaseMatch top = ruling(1L, "높음", "답", 0.85);
        CaseMatch mid = ruling(2L, "중간", "답", 0.70);
        CaseMatch edge = ruling(3L, "경계", "답", 0.60);
        CaseMatch low = ruling(4L, "낮음", "답", 0.59);
        when(caseMapper.search(vector, 5, true)).thenReturn(List.of(top, mid, edge, low));

        assertThat(service.search("해고", 5)).containsExactly(top, mid, edge);
    }

    @Test
    @DisplayName("기준 이상이 1건이고 limit 이 5이면 상위 3건을 돌려준다")
    void returnsTopThreeWhenOnlyOneMeetsThreshold() {
        CaseMatch first = ruling(1L, "하나", "답", 0.65);
        CaseMatch second = ruling(2L, "둘", "답", 0.50);
        CaseMatch third = ruling(3L, "셋", "답", 0.45);
        CaseMatch fourth = ruling(4L, "넷", "답", 0.40);
        CaseMatch fifth = ruling(5L, "다섯", "답", 0.35);
        when(caseMapper.search(vector, 5, true)).thenReturn(List.of(first, second, third, fourth, fifth));

        assertThat(service.search("해고", 5)).containsExactly(first, second, third);
    }

    @Test
    @DisplayName("전부 기준 미만이어도 결과를 비우지 않고 상위 3건을 돌려준다")
    void returnsTopThreeWhenNoneMeetsThreshold() {
        CaseMatch first = ruling(1L, "하나", "답", 0.45);
        CaseMatch second = ruling(2L, "둘", "답", 0.30);
        CaseMatch third = ruling(3L, "셋", "답", 0.20);
        CaseMatch fourth = ruling(4L, "넷", "답", 0.10);
        when(caseMapper.search(vector, 5, true)).thenReturn(List.of(first, second, third, fourth));

        assertThat(service.search("해고", 5)).containsExactly(first, second, third);
    }

    @Test
    @DisplayName("limit 이 1이면 기준 미만이어도 1건을 돌려준다")
    void returnsOneRowWhenLimitIsOneEvenBelowThreshold() {
        CaseMatch only = ruling(1L, "하나", "답", 0.10);
        when(caseMapper.search(vector, 1, true)).thenReturn(List.of(only));

        assertThat(service.search("해고", 1)).containsExactly(only);
    }

    @Test
    @DisplayName("search_cases 바닥 설정은 search_rulings 에 영향이 없다(바닥보다 낮아도 상위 3건)")
    void ignoresSearchCasesFloor() {
        RulingSearchService configured =
                new RulingSearchService(embedding, caseMapper, new SearchProperties(0.80, 0.60, 0.90, 0.90));
        CaseMatch first = ruling(1L, "하나", "답", 0.45);
        CaseMatch second = ruling(2L, "둘", "답", 0.30);
        CaseMatch third = ruling(3L, "셋", "답", 0.20);
        when(caseMapper.search(vector, 5, true)).thenReturn(List.of(first, second, third));

        assertThat(configured.search("해고", 5)).containsExactly(first, second, third);
    }

    @Test
    @DisplayName("mapper 결과가 0건이면 빈 목록이다")
    void returnsEmptyWhenMapperFindsNothing() {
        when(caseMapper.search(vector, 3, true)).thenReturn(List.of());

        assertThat(service.search("해고", 3)).isEmpty();
    }

    @Test
    @DisplayName("유사도가 기준과 같은 행은 기준 충족이다")
    void similarityEqualToThresholdMeetsIt() {
        CaseMatch a = ruling(1L, "가", "답", 0.90);
        CaseMatch b = ruling(2L, "나", "답", 0.75);
        CaseMatch c = ruling(3L, "다", "답", 0.65);
        CaseMatch edge = ruling(4L, "경계", "답", 0.60);
        CaseMatch below = ruling(5L, "미만", "답", 0.59);
        when(caseMapper.search(vector, 5, true)).thenReturn(List.of(a, b, c, edge, below));

        // 경계값이 기준 충족이면 기준 이상이 4건이라 그 4건이 나온다. 아니라면 3건뿐이라 fallback 상위 3건이 나온다.
        assertThat(service.search("해고", 5)).containsExactly(a, b, c, edge);
    }
}
