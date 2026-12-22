package com.ssafy.jilpungnodong.entity;

import java.time.Instant;
import java.util.UUID;

public record ChatEvaluation(
        UUID evaluationId,
        long memberId,
        String question,
        String baselineResult,
        String optimizedResult,
        Instant createdAt
) {
}
