package com.ssafy.jilpungnodong.dto.metrics;

import java.util.List;

/**
 * 한 요청의 모델 호출들을 합친 값. 호출이 하나라도 시작됐고 모든 호출이 사용량을 보고했을 때만 토큰 합계가 있고,
 * 그 밖에는 둘 다 null 이다(일부만 더한 값을 합계로 내지 않는다. 0 으로 채우지도 않는다).
 */
public record LlmUsageSummary(List<LlmCallUsage> calls, Long inputTokens, Long outputTokens) {

    public static LlmUsageSummary of(List<LlmCallUsage> calls) {
        if (calls.isEmpty() || !calls.stream().allMatch(LlmCallUsage::reported)) {
            return new LlmUsageSummary(calls, null, null);
        }
        long input = calls.stream().mapToLong(LlmCallUsage::inputTokens).sum();
        long output = calls.stream().mapToLong(LlmCallUsage::outputTokens).sum();
        return new LlmUsageSummary(calls, input, output);
    }

    public int callCount() {
        return calls.size();
    }
}
