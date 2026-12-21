package com.ssafy.jilpungnodong.service;

import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * 유사도 기준을 넘는 결과가 모자라도 결과를 비우지 않는 선택 규칙.
 *
 * 입력은 유사도 내림차순이라고 가정하고 다시 정렬하지 않는다(mapper 가 그렇게 돌려준다).
 * 기준 이상(유사도 == 기준 포함)인 행이 min(MIN_RESULTS, limit)건 이상이면 기준 이상인 행만 돌려준다.
 * 그보다 적으면 기준과 무관하게 앞에서 min(MIN_RESULTS, limit)건을 돌려준다(기준 이상인 행도 여기에 들어 있다).
 * 호출하는 쪽은 각 행의 유사도를 함께 내려보내 소비자가 약한 후보를 구별하게 해야 한다.
 */
final class SimilarityFallback {

    /** 기준을 넘는 행이 이만큼 없으면 기준 미만이어도 상위 이만큼을 돌려준다. */
    static final int MIN_RESULTS = 3;

    private SimilarityFallback() {
    }

    static <T> List<T> select(
            List<T> matches,
            int limit,
            double threshold,
            ToDoubleFunction<? super T> similarity
    ) {
        int wanted = Math.min(MIN_RESULTS, limit);

        List<T> meetingThreshold = matches.stream()
                .filter(match -> similarity.applyAsDouble(match) >= threshold)
                .toList();
        if (meetingThreshold.size() >= wanted) {
            return meetingThreshold;
        }

        return matches.stream().limit(wanted).toList();
    }
}
