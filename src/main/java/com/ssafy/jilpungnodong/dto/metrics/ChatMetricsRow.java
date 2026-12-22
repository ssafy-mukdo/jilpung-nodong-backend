package com.ssafy.jilpungnodong.dto.metrics;

import com.ssafy.jilpungnodong.entity.MetricsResponseType;
import com.ssafy.jilpungnodong.entity.MetricsStatus;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * chat_metrics 조회 한 행. MyBatis 가 필드에 직접 값을 채운다.
 * 질문자와 대화 내용으로 이어지는 user_message_id 와 검증 상세 jev_metrics 는 일부러 읽지 않는다.
 * requestId 는 MyBatis 에 UUID 변환기가 없어 문자열로 받고, modelUsage 는 JSON 문자열 그대로 받는다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChatMetricsRow {

    private String requestId;

    private MetricsResponseType responseType;

    private MetricsStatus status;

    private Double faqSimilarity;

    private String jevResult;

    private int llmCallCount;

    private Long inputTokens;

    private Long outputTokens;

    private Long embeddingTokens;

    private String modelUsage;

    private Long latencyMs;

    private Instant createdAt;

    private String errorCode;
}
