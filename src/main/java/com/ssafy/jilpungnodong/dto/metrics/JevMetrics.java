package com.ssafy.jilpungnodong.dto.metrics;

/**
 * chat_metrics.jev_metrics 에 JSON 으로 남기는 FAQ 판정 호출 요약. calls 는 실패한 호출을 포함한 호출 수이고,
 * totalTokens 는 모든 호출이 사용량을 보고했을 때만 합계이며 아니면 null 이다.
 */
public record JevMetrics(int calls, Long totalTokens) {
}
