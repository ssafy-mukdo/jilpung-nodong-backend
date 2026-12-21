package com.ssafy.jilpungnodong.dto.metrics;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * chat_metrics 집계 한 줄. MyBatis 가 필드에 직접 값을 채운다.
 * 토큰 합계와 평균 지연은 값이 하나도 없으면 null 이다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MetricsSummaryRow {

    private long totalRequests;

    private long successRequests;

    private long failedRequests;

    private long cancelledRequests;

    private long runningRequests;

    private long faqResponses;

    private long llmResponses;

    private long llmCallCount;

    private Long inputTokens;

    private Long outputTokens;

    private Long embeddingTokens;

    private long tokenMissingRequests;

    private Long averageLatencyMs;
}
