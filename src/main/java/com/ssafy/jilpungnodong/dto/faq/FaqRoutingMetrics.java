package com.ssafy.jilpungnodong.dto.faq;

/**
 * optimized 모드에서 FAQ 후보 검색과 판정이 chat_metrics 에 남길 값. 판정을 부르기 전에 끝난 요청은 status 가 null 이다.
 * 토큰 수는 보고받지 못했으면 null 이다(0 으로 채우지 않는다).
 */
public record FaqRoutingMetrics(
        Double score,
        FaqAnswerDecisionStatus status,
        Long embeddingTokens,
        int decisionCalls,
        Long decisionTokens
) {

    /** 후보 검색까지만 끝나고 판정이 끝나지 못한 요청의 값. */
    public static FaqRoutingMetrics searchOnly(Long embeddingTokens) {
        return new FaqRoutingMetrics(null, null, embeddingTokens, 0, null);
    }

    public static FaqRoutingMetrics of(Long embeddingTokens, FaqAnswerDecision decision) {
        return new FaqRoutingMetrics(
                decision.score(), decision.status(), embeddingTokens, decision.calls(), decision.totalTokens());
    }
}
