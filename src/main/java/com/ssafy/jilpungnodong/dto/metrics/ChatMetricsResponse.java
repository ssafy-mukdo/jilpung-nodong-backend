package com.ssafy.jilpungnodong.dto.metrics;

import com.ssafy.jilpungnodong.entity.MetricsResponseType;
import com.ssafy.jilpungnodong.entity.MetricsStatus;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * 요청 한 건의 지표. 질문과 답변 본문, 회원과 방 식별자, 검증 상세는 담지 않는다.
 * modelUsage 는 호출별 사용량 JSON 이다. 모델을 한 번도 부르지 않았으면 {"calls":[]} 이고, null 이면 아직 RUNNING 인 행이거나
 * 저장된 값이 없는 행이다.
 * errorCode 는 error 이벤트로 끝난 요청이 클라이언트에 보낸 오류 코드이고, 그 밖의 요청은 null 이다.
 */
public record ChatMetricsResponse(
        UUID requestId,
        MetricsResponseType responseType,
        MetricsStatus status,
        Double faqSimilarity,
        String jevResult,
        int llmCallCount,
        Long inputTokens,
        Long outputTokens,
        Long embeddingTokens,
        JsonNode modelUsage,
        Long latencyMs,
        Instant createdAt,
        String errorCode
) {

    public static ChatMetricsResponse from(ChatMetricsRow row, JsonNode modelUsage) {
        return new ChatMetricsResponse(
                UUID.fromString(row.getRequestId()),
                row.getResponseType(),
                row.getStatus(),
                row.getFaqSimilarity(),
                row.getJevResult(),
                row.getLlmCallCount(),
                row.getInputTokens(),
                row.getOutputTokens(),
                row.getEmbeddingTokens(),
                modelUsage,
                row.getLatencyMs(),
                row.getCreatedAt(),
                row.getErrorCode()
        );
    }
}
