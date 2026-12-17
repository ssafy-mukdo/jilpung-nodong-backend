package com.ssafy.jilpungnodong.dto.metrics;

/**
 * 기간 요약. 토큰 합계는 보고된 값이 하나도 없으면 null 이고, averageLatencyMs 는 성공한 요청만으로 낸 평균이다.
 * tokenMissingRequests 는 끝났는데 입력이나 출력 토큰을 알 수 없는 LLM 요청 수다.
 */
public record MetricsSummaryResponse(
        long totalRequests,
        long successRequests,
        long failedRequests,
        long cancelledRequests,
        long runningRequests,
        long faqResponses,
        long llmResponses,
        long llmCallCount,
        Long inputTokens,
        Long outputTokens,
        Long embeddingTokens,
        long tokenMissingRequests,
        Long averageLatencyMs
) {

    public static MetricsSummaryResponse from(MetricsSummaryRow row) {
        return new MetricsSummaryResponse(
                row.getTotalRequests(),
                row.getSuccessRequests(),
                row.getFailedRequests(),
                row.getCancelledRequests(),
                row.getRunningRequests(),
                row.getFaqResponses(),
                row.getLlmResponses(),
                row.getLlmCallCount(),
                row.getInputTokens(),
                row.getOutputTokens(),
                row.getEmbeddingTokens(),
                row.getTokenMissingRequests(),
                row.getAverageLatencyMs()
        );
    }
}
