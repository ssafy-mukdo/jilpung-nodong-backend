package com.ssafy.jilpungnodong.service;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 검색 유사도 기준값(유사도 = 1 - 코사인 거리). 이 값 미만은 약한 후보로 표시된다.
 * search_cases 는 기준(0.70) 이상이 3건(limit 이 더 작으면 limit 건) 이상이면 기준 이상만 반환하고,
 * 부족하면 바닥(0.60) 이상인 것을 위에서부터 3건까지 반환하며 0건일 수 있다.
 * search_rulings 는 바닥이 없어 부족하면 상위 3건까지 반환한다(SimilarityFallback).
 * 2026-12 바꿔 말하기 20문항과 질의회시 6문항의 유사도 분포로 정했다.
 * 바닥값은 2026-12 바꿔 말하기 20문항에서 정답 사례 유사도 최저가 0.61 안팎이라 0.60 으로 정했다.
 *
 * faqSimilarityThreshold: 현재 검색 필터로 쓰지 않는다.
 * caseSimilarityThreshold: search_rulings 가 "기준 충족"으로 보는 유사도.
 * counselCaseSimilarityThreshold: search_cases 가 "기준 충족"으로 보는 유사도.
 * counselCaseSimilarityFloor: search_cases 가 기준 미만 결과를 채울 때의 하한(counselCaseSimilarityThreshold 이하여야 한다).
 */
@ConfigurationProperties(prefix = "search")
public record SearchProperties(
        @DefaultValue("0.80") double faqSimilarityThreshold,
        @DefaultValue("0.60") double caseSimilarityThreshold,
        @DefaultValue("0.70") double counselCaseSimilarityThreshold,
        @DefaultValue("0.60") double counselCaseSimilarityFloor
) {

    public SearchProperties {
        if (!isRatio(faqSimilarityThreshold)) {
            throw new IllegalArgumentException("search.faq-similarity-threshold는 0 이상 1 이하여야 합니다.");
        }
        if (!isRatio(caseSimilarityThreshold)) {
            throw new IllegalArgumentException("search.case-similarity-threshold는 0 이상 1 이하여야 합니다.");
        }
        if (!isRatio(counselCaseSimilarityThreshold)) {
            throw new IllegalArgumentException("search.counsel-case-similarity-threshold는 0 이상 1 이하여야 합니다.");
        }
        if (!isRatio(counselCaseSimilarityFloor)) {
            throw new IllegalArgumentException("search.counsel-case-similarity-floor는 0 이상 1 이하여야 합니다.");
        }
        if (counselCaseSimilarityFloor > counselCaseSimilarityThreshold) {
            throw new IllegalArgumentException(
                    "search.counsel-case-similarity-floor는 search.counsel-case-similarity-threshold 이하여야 합니다.");
        }
    }

    // NaN 은 어떤 비교도 거짓이 되므로 "x < 0 || x > 1" 로는 걸러지지 않는다. 범위 안인지를 직접 확인한다.
    private static boolean isRatio(double value) {
        return value >= 0 && value <= 1;
    }
}
