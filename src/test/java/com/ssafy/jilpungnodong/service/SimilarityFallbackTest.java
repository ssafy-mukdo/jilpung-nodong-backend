package com.ssafy.jilpungnodong.service;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class SimilarityFallbackTest {

    private static final double THRESHOLD = 0.70;

    private static List<Double> select(List<Double> similarities, int limit) {
        return select(similarities, limit, SimilarityFallback.NO_FLOOR);
    }

    private static List<Double> select(List<Double> similarities, int limit, double floor) {
        return SimilarityFallback.select(similarities, limit, THRESHOLD, floor, Double::doubleValue);
    }

    @Test
    @DisplayName("기준 이상이 3건 이상이면 기준 이상인 행만 돌려준다")
    void returnsOnlyRowsMeetingThresholdWhenEnoughMeetIt() {
        List<Double> found = select(List.of(0.91, 0.85, 0.72, 0.65, 0.40), 5);

        assertThat(found).containsExactly(0.91, 0.85, 0.72);
    }

    @Test
    @DisplayName("기준 이상이 3건보다 많으면 limit 안에서 전부 돌려준다")
    void returnsAllRowsMeetingThresholdEvenWhenMoreThanMinimum() {
        List<Double> found = select(List.of(0.95, 0.90, 0.85, 0.80, 0.75), 5);

        assertThat(found).containsExactly(0.95, 0.90, 0.85, 0.80, 0.75);
    }

    @Test
    @DisplayName("기준 이상이 1건이고 limit 이 5이면 기준과 무관하게 상위 3건을 돌려준다")
    void fallsBackToTopThreeWhenOnlyOneMeetsThreshold() {
        List<Double> found = select(List.of(0.75, 0.60, 0.55, 0.50, 0.30), 5);

        assertThat(found).containsExactly(0.75, 0.60, 0.55);
    }

    @Test
    @DisplayName("전부 기준 미만이면 상위 3건을 돌려준다")
    void fallsBackToTopThreeWhenNoneMeetsThreshold() {
        List<Double> found = select(List.of(0.69, 0.60, 0.50, 0.40, 0.30), 5);

        assertThat(found).containsExactly(0.69, 0.60, 0.50);
    }

    @Test
    @DisplayName("limit 이 1이면 기준 미만이어도 1건을 돌려준다")
    void returnsOneRowWhenLimitIsOneEvenBelowThreshold() {
        List<Double> found = select(List.of(0.30), 1);

        assertThat(found).containsExactly(0.30);
    }

    @Test
    @DisplayName("limit 이 2이면 기준 이상이 2건일 때 그 2건만, 1건일 때는 상위 2건을 돌려준다")
    void minimumFollowsLimitWhenLimitIsBelowThree() {
        assertThat(select(List.of(0.90, 0.80), 2)).containsExactly(0.90, 0.80);
        assertThat(select(List.of(0.90, 0.60), 2)).containsExactly(0.90, 0.60);
    }

    @Test
    @DisplayName("기준 이상과 미만이 섞여 있고 전체가 3건보다 적으면 있는 만큼 돌려준다")
    void returnsEverythingWhenFewerRowsThanMinimum() {
        List<Double> found = select(List.of(0.90, 0.40), 5);

        assertThat(found).containsExactly(0.90, 0.40);
    }

    @Test
    @DisplayName("결과가 0건이면 빈 목록이다")
    void emptyInputGivesEmptyList() {
        assertThat(select(List.of(), 5)).isEmpty();
    }

    @Test
    @DisplayName("결과가 최소 개수보다 적게 와도 있는 만큼만 돌려준다")
    void returnsWhatThereIsWhenFewerThanMinimum() {
        assertThat(select(List.of(0.40), 5)).containsExactly(0.40);
        assertThat(select(List.of(0.40, 0.30), 5)).containsExactly(0.40, 0.30);
    }

    @Test
    @DisplayName("유사도가 기준과 같으면 기준 충족으로 센다")
    void similarityEqualToThresholdMeetsIt() {
        // 경계값이 기준 충족이면 기준 이상이 4건이라 그 4건이 나온다. 아니라면 3건뿐이라 fallback 상위 3건이 나온다.
        List<Double> found = select(List.of(0.90, 0.80, 0.75, THRESHOLD, 0.69), 5);

        assertThat(found).containsExactly(0.90, 0.80, 0.75, THRESHOLD);
    }

    @Test
    @DisplayName("기준 직전 값(기준보다 작은 값)은 기준 충족이 아니다")
    void similarityJustBelowThresholdDoesNotMeetIt() {
        double justBelow = Math.nextDown(THRESHOLD);

        // 기준 이상이 3건(0.80, 0.75, 기준과 같은 값)이라 fallback 없이 그 3건만 나온다. justBelow 가 기준 충족으로 세어지면 4건이 된다.
        List<Double> found = select(List.of(0.80, 0.75, THRESHOLD, justBelow), 4);

        assertThat(found).containsExactly(0.80, 0.75, THRESHOLD);
    }

    @Test
    @DisplayName("기준 이상이 부족하면 floor 이상인 행만 돌려준다(floor 와 같은 값은 포함)")
    void fallbackKeepsOnlyRowsAtOrAboveFloor() {
        List<Double> found = select(List.of(0.75, 0.60, Math.nextDown(0.60), 0.50), 5, 0.60);

        assertThat(found).containsExactly(0.75, 0.60);
    }

    @Test
    @DisplayName("전부 floor 보다 낮으면 빈 목록이다")
    void emptyWhenEveryRowIsBelowFloor() {
        assertThat(select(List.of(0.59, 0.50, 0.40), 5, 0.60)).isEmpty();
    }

    @Test
    @DisplayName("floor 가 있어도 min(3, limit)건을 넘겨 채우지 않는다")
    void floorDoesNotExceedWantedCount() {
        assertThat(select(List.of(0.69, 0.68, 0.67, 0.66, 0.65), 5, 0.60)).containsExactly(0.69, 0.68, 0.67);
        assertThat(select(List.of(0.69, 0.68, 0.67), 1, 0.60)).containsExactly(0.69);
    }

    @Test
    @DisplayName("mapper 가 준 순서를 바꾸지 않는다")
    void keepsInputOrder() {
        List<Double> found = select(List.of(0.80, 0.95, 0.75), 3);

        assertThat(found).containsExactly(0.80, 0.95, 0.75);
    }
}
