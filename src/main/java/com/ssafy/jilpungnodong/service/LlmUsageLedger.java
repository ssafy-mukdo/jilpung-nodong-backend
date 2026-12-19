package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.metrics.LlmCallUsage;

import java.util.ArrayList;
import java.util.List;

/**
 * 한 번의 질문(요청) 동안 일어난 모델 호출을 호출 단위로 모은다. 도구 호출이 끼면 한 질문에 모델 호출이 여러 번이고,
 * 호출은 스트리밍 스레드에서 일어나므로 동기화한다. 요청마다 새로 만들어 쓴다.
 *
 * 호출이 시작될 때 항목을 먼저 만들므로, 응답이 끝나지 않은 호출도 llm_call_count 에는 잡히고 사용량은 null 로 남는다.
 */
public final class LlmUsageLedger {

    private final List<LlmCall> calls = new ArrayList<>();

    public LlmCall begin() {
        LlmCall call = new LlmCall();
        synchronized (this) {
            calls.add(call);
        }
        return call;
    }

    public synchronized List<LlmCallUsage> snapshot() {
        return calls.stream().map(LlmCall::snapshot).toList();
    }
}
