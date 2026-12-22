package com.ssafy.jilpungnodong.dto.evaluation;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

public record EvaluationDetail(
        UUID evaluationId,
        Instant createdAt,
        String content,
        EvaluationStatus status,
        EvaluationResult baseline,
        EvaluationResult optimized,
        Comparison comparison
) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Comparison(
            Integer llmCallsSaved,
            Double llmTokenReductionPct,
            Double latencyReductionPct,
            BigDecimal costSavedUsd,
            Double costReductionPct
    ) {
    }
}
