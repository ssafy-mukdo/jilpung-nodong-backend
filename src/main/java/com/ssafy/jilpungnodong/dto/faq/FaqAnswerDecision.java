package com.ssafy.jilpungnodong.dto.faq;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;

public record FaqAnswerDecision(
        FaqAnswerDecisionStatus status,
        FaqMatch selectedFaq,
        FaqAnswerScores selectedScores,
        String model,
        long latencyMillis,
        Long totalTokens
) {
}
