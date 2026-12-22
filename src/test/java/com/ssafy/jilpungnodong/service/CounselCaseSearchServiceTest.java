package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.mapper.FaqMapper;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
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
    // 기준값을 서로 다르게 둔다. search_cases 는 counselCase 기준(0.70)과 바닥(0.60)만 쓰고 faq(0.80)와 case(0.50)는 쓰지 않는다.
    private final CounselCaseSearchService service =
            new CounselCaseSearchService(embedding, faqMapper, new SearchProperties(0.80, 0.50, 0.70, 0.60));

    private final float[] vector = {1f};

    @BeforeEach
    void stubEmbedding() {
        when(embedding.embed("연차")).thenReturn(vector);
    }

    @Test
    @DisplayName("활성 행만 보도록 activeOnly=true 로 검색한다")
    void searchesActiveRowsOnly() {
        when(faqMapper.search(vector, 5, true)).thenReturn(List.of());

        service.search("연차", 5);

        verify(faqMapper).search(vector, 5, true);
    }

    @Test
    @DisplayName("기준 이상이 3건 이상이면 기준 이상인 행만 돌려준다(0.80 미만이어도 0.70 이상이면 포함)")
    void returnsOnlyRowsMeetingThresholdWhenAtLeastThreeMeetIt() {
        FaqMatch top = faq(1L, "높음", "답", 0.91);
        FaqMatch mid = faq(2L, "중간", "답", 0.75);
        FaqMatch edge = faq(3L, "경계", "답", 0.70);
        FaqMatch low = faq(4L, "낮음", "답", 0.69);
        when(faqMapper.search(vector, 5, true)).thenReturn(List.of(top, mid, edge, low));

        assertThat(service.search("연차", 5)).containsExactly(top, mid, edge);
    }

    @Test
    @DisplayName("기준 이상이 1건이고 limit 이 5이면 상위 3건을 돌려준다")
    void returnsTopThreeWhenOnlyOneMeetsThreshold() {
        FaqMatch first = faq(1L, "하나", "답", 0.72);
        FaqMatch second = faq(2L, "둘", "답", 0.68);
        FaqMatch third = faq(3L, "셋", "답", 0.65);
        FaqMatch fourth = faq(4L, "넷", "답", 0.63);
        FaqMatch fifth = faq(5L, "다섯", "답", 0.61);
        when(faqMapper.search(vector, 5, true)).thenReturn(List.of(first, second, third, fourth, fifth));

        assertThat(service.search("연차", 5)).containsExactly(first, second, third);
    }

    @Test
    @DisplayName("전부 기준 미만이어도 바닥 이상이면 상위 3건을 돌려준다")
    void returnsTopThreeWhenNoneMeetsThreshold() {
        FaqMatch first = faq(1L, "하나", "답", 0.69);
        FaqMatch second = faq(2L, "둘", "답", 0.66);
        FaqMatch third = faq(3L, "셋", "답", 0.63);
        FaqMatch fourth = faq(4L, "넷", "답", 0.61);
        when(faqMapper.search(vector, 5, true)).thenReturn(List.of(first, second, third, fourth));

        assertThat(service.search("연차", 5)).containsExactly(first, second, third);
    }

    @Test
    @DisplayName("limit 이 1이면 기준 미만이어도 바닥 이상 1건을 돌려준다")
    void returnsOneRowWhenLimitIsOneEvenBelowThreshold() {
        FaqMatch only = faq(1L, "하나", "답", 0.65);
        when(faqMapper.search(vector, 1, true)).thenReturn(List.of(only));

        assertThat(service.search("연차", 1)).containsExactly(only);
    }

    @Test
    @DisplayName("바닥(0.60)보다 낮은 행은 채우지 않는다(바닥과 같은 값은 포함)")
    void appliesSimilarityFloor() {
        FaqMatch first = faq(1L, "하나", "답", 0.65);
        FaqMatch second = faq(2L, "둘", "답", 0.60);
        FaqMatch third = faq(3L, "셋", "답", 0.59);
        when(faqMapper.search(vector, 5, true)).thenReturn(List.of(first, second, third));

        assertThat(service.search("연차", 5)).containsExactly(first, second);
    }

    @Test
    @DisplayName("전부 바닥보다 낮으면 빈 목록이다")
    void returnsEmptyWhenEveryRowIsBelowFloor() {
        FaqMatch first = faq(1L, "하나", "답", 0.59);
        FaqMatch second = faq(2L, "둘", "답", 0.40);
        when(faqMapper.search(vector, 5, true)).thenReturn(List.of(first, second));

        assertThat(service.search("연차", 5)).isEmpty();
    }

    @Test
    @DisplayName("mapper 결과가 0건이면 빈 목록이다")
    void returnsEmptyWhenMapperFindsNothing() {
        when(faqMapper.search(vector, 3, true)).thenReturn(List.of());

        assertThat(service.search("연차", 3)).isEmpty();
    }

    @Test
    @DisplayName("유사도가 기준과 같은 행은 기준 충족이다")
    void similarityEqualToThresholdMeetsIt() {
        FaqMatch a = faq(1L, "가", "답", 0.90);
        FaqMatch b = faq(2L, "나", "답", 0.80);
        FaqMatch c = faq(3L, "다", "답", 0.75);
        FaqMatch edge = faq(4L, "경계", "답", 0.70);
        FaqMatch below = faq(5L, "미만", "답", 0.69);
        when(faqMapper.search(vector, 5, true)).thenReturn(List.of(a, b, c, edge, below));

        // 경계값이 기준 충족이면 기준 이상이 4건이라 그 4건이 나온다. 아니라면 3건뿐이라 fallback 상위 3건이 나온다.
        assertThat(service.search("연차", 5)).containsExactly(a, b, c, edge);
    }

    @Test
    @DisplayName("빈 질문이면 임베딩 단계에서 막혀 DB 를 조회하지 않는다")
    void blankQuestionSkipsDatabase() {
        when(embedding.embed(" ")).thenThrow(new IllegalArgumentException("비어 있음"));

        assertThatThrownBy(() -> service.search(" ", 3)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(faqMapper);
    }
}
