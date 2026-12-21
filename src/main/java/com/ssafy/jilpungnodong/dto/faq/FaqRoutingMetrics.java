package com.ssafy.jilpungnodong.dto.faq;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;

import java.util.List;

/**
 * optimized 모드에서 FAQ 후보 검색과 판정이 chat_metrics 에 남길 값. 판정을 부르기 전에 끝난 요청은 status 가 null 이다.
 * 토큰 수는 보고받지 못했으면 null 이다(0 으로 채우지 않는다).
 * score 는 판정을 부른 요청이면 판정 점수이고, 판정을 건너뛴(SKIPPED) 요청이면 후보 1위의 벡터 유사도이다.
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

    /**
     * 판정까지 끝난 요청의 값. 판정을 건너뛴 요청은 판정 점수가 없어, 후보 1위(candidates 의 첫 값)의 유사도를 score 로 남긴다.
     * 판정을 부른 요청의 score 는 판정 점수 그대로이다.
     */
    public static FaqRoutingMetrics of(Long embeddingTokens, FaqAnswerDecision decision, List<FaqMatch> candidates) {
        Double score = decision.status() == FaqAnswerDecisionStatus.SKIPPED
                ? topSimilarity(candidates)
                : decision.score();
        return new FaqRoutingMetrics(
                score, decision.status(), embeddingTokens, decision.calls(), decision.totalTokens());
    }

    private static Double topSimilarity(List<FaqMatch> candidates) {
        return candidates.isEmpty() ? null : candidates.getFirst().getSimilarity();
    }
}
