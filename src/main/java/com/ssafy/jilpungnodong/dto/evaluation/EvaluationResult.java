package com.ssafy.jilpungnodong.dto.evaluation;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ssafy.jilpungnodong.dto.chat.ChatSource;
import com.ssafy.jilpungnodong.exception.ErrorCode;

import java.math.BigDecimal;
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
        String errorCode,
        Cost cost
) {
    public enum Status { SUCCESS, FAILED }

    public enum Role { ANSWER, DECISION, EMBEDDING }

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

    /** 저장하지 않고 응답할 때 저장된 토큰과 현재 단가로 계산한다. hasUnpricedModel 이 true 면 총합은 일부만 반영한 값이다. */
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Cost(String currency, BigDecimal totalCostUsd, boolean hasUnpricedModel, List<ModelCost> models) {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record ModelCost(
            Role role,
            String model,
            Long inputTokens,
            Long outputTokens,
            Long totalTokens,
            BigDecimal costUsd
    ) {
    }

    public EvaluationResult withCost(Cost cost) {
        return new EvaluationResult(status, responseType, answer, sources, latencyMs, llmCallCount,
                inputTokens, outputTokens, faq, errorCode, cost);
    }

    public static EvaluationResult failure(ErrorCode errorCode, Long latencyMs) {
        return failure(errorCode.name(), latencyMs);
    }

    public static EvaluationResult failure(String errorCode, Long latencyMs) {
        return new EvaluationResult(Status.FAILED, null, null, List.of(), latencyMs,
                null, null, null, null, errorCode, null);
    }
}
