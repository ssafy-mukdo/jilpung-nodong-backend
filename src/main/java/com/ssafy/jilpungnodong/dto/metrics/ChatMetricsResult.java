package com.ssafy.jilpungnodong.dto.metrics;

import com.ssafy.jilpungnodong.entity.MetricsResponseType;
import com.ssafy.jilpungnodong.entity.MetricsStatus;

import java.time.Instant;

/**
 * 요청이 끝났을 때 chat_metrics 행에 채울 값. FAQ 유사도, 검증 결과, 임베딩 토큰은 아직 채우는 쪽이 없어 null 이다.
 * FAQ 판정에 쓴 모델 호출과 토큰도 아직 세지 않는다.
 * 토큰 수는 모든 모델 호출이 사용량을 보고했을 때만 값이 있다.
 * createdAt 은 요청을 접수한 시각이다. 시작 기록이 없어 끝난 행을 새로 넣을 때 created_at 으로 쓴다.
 */
public record ChatMetricsResult(
        MetricsStatus status,
        MetricsResponseType responseType,
        Double faqSimilarity,
        String jevResult,
        int llmCallCount,
        Long inputTokens,
        Long outputTokens,
        Long embeddingTokens,
        String jevMetrics,
        String modelUsage,
        long latencyMs,
        Instant createdAt
) {

    /**
     * 모델 호출 결과로 만든다. 모델을 한 번도 부르지 않고 끝난 요청은 응답 종류를 정할 수 없어 null 로 둔다.
     * modelUsage 는 호출별 내역의 JSON 문자열이다.
     */
    public static ChatMetricsResult ofLlm(
            MetricsStatus status,
            LlmUsageSummary usage,
            String modelUsage,
            long latencyMs,
            Instant createdAt
    ) {
        MetricsResponseType responseType = usage.callCount() > 0 ? MetricsResponseType.LLM : null;
        return of(status, responseType, usage, modelUsage, latencyMs, createdAt);
    }

    /**
     * FAQ 답변으로 응답한 요청의 결과로 만든다. 응답 종류는 모델 호출 여부와 상관없이 FAQ 이다.
     * FAQ 유사도와 판정 결과는 아직 채우지 않는다.
     */
    public static ChatMetricsResult ofFaq(
            MetricsStatus status,
            LlmUsageSummary usage,
            String modelUsage,
            long latencyMs,
            Instant createdAt
    ) {
        return of(status, MetricsResponseType.FAQ, usage, modelUsage, latencyMs, createdAt);
    }

    private static ChatMetricsResult of(
            MetricsStatus status,
            MetricsResponseType responseType,
            LlmUsageSummary usage,
            String modelUsage,
            long latencyMs,
            Instant createdAt
    ) {
        return new ChatMetricsResult(
                status,
                responseType,
                null,
                null,
                usage.callCount(),
                usage.inputTokens(),
                usage.outputTokens(),
                null,
                null,
                modelUsage,
                latencyMs,
                createdAt
        );
    }
}
