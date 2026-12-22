package com.ssafy.jilpungnodong.dto.evaluation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ssafy.jilpungnodong.dto.chat.ChatSource;
import com.ssafy.jilpungnodong.exception.ErrorCode;

import java.util.List;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record EvaluationResult(
        Status status,
        String responseType,
        String answer,
        List<ChatSource> sources,
        Long latencyMs,
        Integer llmCallCount,
        Long inputTokens,
        Long outputTokens,
        Faq faq,
        String errorCode
) {
    public enum Status { SUCCESS, FAILED }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Faq(
            Double topSimilarity,
            Long selectedFaqId,
            String decisionStatus,
            Double decisionScore,
            Integer decisionCalls,
            Long decisionTokens,
            Long embeddingTokens
    ) {
    }

    public static EvaluationResult failure(ErrorCode errorCode, Long latencyMs) {
        return failure(errorCode.name(), latencyMs);
    }

    public static EvaluationResult failure(String errorCode, Long latencyMs) {
        return new EvaluationResult(Status.FAILED, null, null, List.of(), latencyMs,
                null, null, null, null, errorCode);
    }
}
