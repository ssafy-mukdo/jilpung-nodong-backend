package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.metrics.LlmCallUsage;

import java.util.concurrent.atomic.AtomicReference;

/**
 * 모델 호출 한 번의 기록. 호출이 시작될 때 만들어지고, 응답 조각이 도착할 때마다 모델 이름과 사용량이 채워진다.
 * 상태는 불변 레코드를 통째로 교체하므로 여러 스레드가 읽어도 일부만 바뀐 값을 보지 않는다.
 */
public final class LlmCall {

    private final AtomicReference<LlmCallUsage> usage = new AtomicReference<>(new LlmCallUsage(null, null, null));

    void reportModel(String model) {
        usage.updateAndGet(current -> new LlmCallUsage(model, current.inputTokens(), current.outputTokens()));
    }

    void reportTokens(int inputTokens, int outputTokens) {
        usage.updateAndGet(current -> new LlmCallUsage(current.model(), inputTokens, outputTokens));
    }

    public LlmCallUsage snapshot() {
        return usage.get();
    }
}
