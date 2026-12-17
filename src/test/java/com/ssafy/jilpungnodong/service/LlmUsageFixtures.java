package com.ssafy.jilpungnodong.service;

/**
 * 다른 패키지의 테스트가 모델 호출 기록을 흉내 낼 수 있게 LlmCall 의 보고 메서드를 열어 주는 테스트 전용 도우미.
 */
public final class LlmUsageFixtures {

    private LlmUsageFixtures() {
    }

    /** 모델 호출 하나를 시작하고 사용량까지 보고된 상태로 만든다. */
    public static void reported(LlmUsageLedger ledger, String model, int inputTokens, int outputTokens) {
        LlmCall call = ledger.begin();
        call.reportModel(model);
        call.reportTokens(inputTokens, outputTokens);
    }

    /** 모델 호출 하나를 시작만 하고 아무것도 보고되지 않은 상태로 둔다. */
    public static void started(LlmUsageLedger ledger) {
        ledger.begin();
    }
}
