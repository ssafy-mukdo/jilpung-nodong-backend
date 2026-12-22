package com.ssafy.jilpungnodong.dto.metrics;

import com.ssafy.jilpungnodong.dto.faq.FaqRoutingMetrics;
import com.ssafy.jilpungnodong.entity.MetricsResponseType;
import com.ssafy.jilpungnodong.entity.MetricsStatus;

import java.time.Instant;

/**
 * 요청이 끝났을 때 chat_metrics 행에 채울 값. FAQ 유사도, 검증 결과, 임베딩 토큰, 검증 지표는 optimized 모드의 FAQ 판정을
 * 거친 요청만 withRouting 으로 채우고, 그 밖의 요청은 null 이다. 판정을 건너뛴(SKIPPED) 요청의 FAQ 유사도는 판정 점수가
 * 아니라 후보 1위의 벡터 유사도이다.
 * 토큰 수는 모든 모델 호출이 사용량을 보고했을 때만 값이 있다.
 * createdAt 은 요청을 접수한 시각이다. 시작 기록이 없어 끝난 행을 새로 넣을 때 created_at 으로 쓴다.
 * errorCode 는 error 이벤트로 끝난 요청이 클라이언트에 보낸 ErrorCode 이름이고, 그 밖의 요청은 null 이다.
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
        Instant createdAt,
        String errorCode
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
     * FAQ 유사도와 판정 결과는 withRouting 으로 채운다.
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

    /**
     * FAQ 판정 값을 채운 복사본을 돌려준다. 판정을 거치지 않은 요청(routing 이 null)은 그대로 돌려준다.
     * jevMetrics 는 판정 호출 요약의 JSON 문자열이고, 판정 결과가 없으면 null 이다.
     */
    public ChatMetricsResult withRouting(FaqRoutingMetrics routing, String jevMetrics) {
        if (routing == null) {
            return this;
        }

        return new ChatMetricsResult(
                status,
                responseType,
                routing.score(),
                routing.status() == null ? null : routing.status().name(),
                llmCallCount,
                inputTokens,
                outputTokens,
                routing.embeddingTokens(),
                jevMetrics,
                modelUsage,
                latencyMs,
                createdAt,
                errorCode
        );
    }

    /** error 이벤트로 끝난 요청의 오류 코드를 채운 복사본을 돌려준다. errorCode 가 null 이면 그대로 돌려준다. */
    public ChatMetricsResult withErrorCode(String errorCode) {
        if (errorCode == null) {
            return this;
        }

        return new ChatMetricsResult(
                status,
                responseType,
                faqSimilarity,
                jevResult,
                llmCallCount,
                inputTokens,
                outputTokens,
                embeddingTokens,
                jevMetrics,
                modelUsage,
                latencyMs,
                createdAt,
                errorCode
        );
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
                createdAt,
                null
        );
    }
}
