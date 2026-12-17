package com.ssafy.jilpungnodong.dto.metrics;

import java.util.List;

public record ChatMetricsCursorResponse(
        List<ChatMetricsResponse> content,
        boolean hasNext,
        String nextCursor
) {
}
