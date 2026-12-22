package com.ssafy.jilpungnodong.dto.evaluation;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@JsonInclude(JsonInclude.Include.ALWAYS)
public record EvaluationPage(List<Item> content, boolean hasNext, String nextCursor) {
    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Item(
            UUID evaluationId,
            Instant createdAt,
            String content,
            EvaluationStatus status,
            String optimizedResponseType
    ) {
    }
}
