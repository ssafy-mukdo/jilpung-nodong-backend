package com.ssafy.jilpungnodong.dto.metrics;

/**
 * 모델 호출 한 번의 모델 이름과 토큰 수. 토큰 수가 하나라도 null 이면 그 호출은 사용량을 보고하지 않은 것이다.
 * 모델 이름은 응답 메타데이터에서 읽으므로 한 번도 응답을 받지 못한 호출은 null 이다.
 */
public record LlmCallUsage(String model, Integer inputTokens, Integer outputTokens) {

    public boolean reported() {
        return inputTokens != null && outputTokens != null;
    }
}
