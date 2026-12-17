package com.ssafy.jilpungnodong.dto.metrics;

import java.time.Instant;
import java.util.UUID;

public record ChatMetricsCursor(Instant createdAt, UUID requestId) {
}
