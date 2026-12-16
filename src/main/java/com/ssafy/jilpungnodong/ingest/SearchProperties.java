package com.ssafy.jilpungnodong.ingest;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * 검색 유사도 임계값(1 - 코사인 거리). 아직 검색 서비스가 없어 값만 정의해 둔다.
 * 임시: 실제 질문으로 유사도 분포를 확인한 뒤 확정한다.
 */
@ConfigurationProperties(prefix = "search")
public record SearchProperties(
        @DefaultValue("0.80") double faqSimilarityThreshold,
        @DefaultValue("0.60") double caseSimilarityThreshold
) {

    public SearchProperties {
        if (!isRatio(faqSimilarityThreshold)) {
            throw new IllegalArgumentException("search.faq-similarity-threshold는 0 이상 1 이하여야 합니다.");
        }
        if (!isRatio(caseSimilarityThreshold)) {
            throw new IllegalArgumentException("search.case-similarity-threshold는 0 이상 1 이하여야 합니다.");
        }
    }

    // NaN 은 어떤 비교도 거짓이 되므로 "x < 0 || x > 1" 로는 걸러지지 않는다. 범위 안인지를 직접 확인한다.
    private static boolean isRatio(double value) {
        return value >= 0 && value <= 1;
    }
}
