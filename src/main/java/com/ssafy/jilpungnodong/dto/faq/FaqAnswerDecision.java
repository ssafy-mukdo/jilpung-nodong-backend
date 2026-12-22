package com.ssafy.jilpungnodong.dto.faq;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;

/**
 * FAQ 판정 결과. score 는 점수를 받은 후보 중 가장 높은 점수(채택됐으면 채택한 후보의 점수)이고 받은 점수가 없으면 null 이다.
 * calls 는 판정 호출 수(실패한 호출 포함)이고, totalTokens 는 모든 호출이 사용량을 보고했을 때만 합계이며 아니면 null 이다.
 * 후보 1위의 유사도가 기준보다 낮아 판정을 건너뛴(SKIPPED) 결과는 호출이 없으므로 calls 와 totalTokens 가 0 이고
 * score 는 null 이다.
 */
public record FaqAnswerDecision(
        FaqAnswerDecisionStatus status,
        FaqMatch selectedFaq,
        FaqAnswerScores selectedScores,
        String model,
        long latencyMillis,
        Long totalTokens,
        Double score,
        int calls
) {
}
