package com.ssafy.jilpungnodong.dto.faq;

public record FaqAnswerScores(double sameTarget, double requiredInformation, Long totalTokens) {

    public FaqAnswerScores {
        if (!validProbability(sameTarget) || !validProbability(requiredInformation)) {
            throw new IllegalArgumentException("FAQ 판정 점수는 0~1이어야 합니다.");
        }
    }

    private static boolean validProbability(double value) {
        return value >= 0 && value <= 1;
    }
}
