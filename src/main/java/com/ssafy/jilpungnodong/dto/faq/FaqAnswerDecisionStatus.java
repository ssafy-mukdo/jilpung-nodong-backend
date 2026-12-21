package com.ssafy.jilpungnodong.dto.faq;

public enum FaqAnswerDecisionStatus {
    ACCEPTED,
    REJECTED,
    UNDETERMINED,
    /** 후보 1위의 벡터 유사도가 faq.decision.minimum-similarity 보다 낮아 판정 모델을 부르지 않고 미채택으로 돌아간 경우. */
    SKIPPED
}
