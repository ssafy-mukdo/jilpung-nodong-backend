package com.ssafy.jilpungnodong.service;

import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * 유사도 기준을 넘는 결과가 모자라면 기준 미만 결과로 최소 건수까지 채우는 선택 규칙.
 *
 * 입력은 유사도 내림차순이라고 가정하고 다시 정렬하지 않는다(mapper 가 그렇게 돌려준다).
 * wanted = min(MIN_RESULTS, limit).
 * 기준 이상(유사도 == 기준 포함)인 행이 wanted 건 이상이면 기준 이상인 행만 돌려준다.
 * 그보다 적으면 유사도가 floor 이상(유사도 == floor 포함)인 행을 앞에서부터 wanted 건까지 돌려준다
 * (기준 이상인 행도 여기에 들어 있다). floor 이상인 행이 없으면 빈 목록이다.
 * 호출하는 쪽은 각 행의 유사도를 함께 내려보내 소비자가 약한 후보를 구별하게 해야 한다.
 */
final class SimilarityFallback {

    /** 기준을 넘는 행이 이만큼 없으면 기준 미만 행으로 이만큼까지 채운다. */
    static final int MIN_RESULTS = 3;

    /** 바닥 없음. 기준 미만 행을 채울 때 유사도로 거르지 않는다. */
    static final double NO_FLOOR = Double.NEGATIVE_INFINITY;

    private SimilarityFallback() {
    }

    static <T> List<T> select(
            List<T> matches,
            int limit,
            double threshold,
            double floor,
            ToDoubleFunction<? super T> similarity
    ) {
        int wanted = Math.min(MIN_RESULTS, limit);

        List<T> meetingThreshold = matches.stream()
                .filter(match -> similarity.applyAsDouble(match) >= threshold)
                .toList();
        if (meetingThreshold.size() >= wanted) {
            return meetingThreshold;
        }

        return matches.stream()
                .filter(match -> similarity.applyAsDouble(match) >= floor)
                .limit(wanted)
                .toList();
    }
}
