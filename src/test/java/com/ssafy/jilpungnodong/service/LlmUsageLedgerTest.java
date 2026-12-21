package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.metrics.LlmCallUsage;
import com.ssafy.jilpungnodong.dto.metrics.LlmUsageSummary;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LlmUsageLedgerTest {

    @Test
    @DisplayName("호출이 없으면 기록은 비어 있고 합계는 0 이 아니라 NULL 이다")
    void emptyLedgerHasNullTotals() {
        LlmUsageSummary summary = LlmUsageSummary.of(new LlmUsageLedger().snapshot());

        assertThat(summary.callCount()).isZero();
        assertThat(summary.inputTokens()).isNull();
        assertThat(summary.outputTokens()).isNull();
    }

    @Test
    @DisplayName("모든 호출이 사용량을 보고하면 호출별 값을 합산한다")
    void sumsWhenEveryCallReported() {
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
        LlmUsageFixtures.reported(ledger, "gpt-test", 20, 7);

        LlmUsageSummary summary = LlmUsageSummary.of(ledger.snapshot());

        assertThat(summary.callCount()).isEqualTo(2);
        assertThat(summary.inputTokens()).isEqualTo(28L);
        assertThat(summary.outputTokens()).isEqualTo(12L);
    }

    @Test
    @DisplayName("사용량을 보고하지 않은 호출이 하나라도 있으면 합계는 일부만 더하지 않고 NULL 이다")
    void totalsAreNullWhenAnyCallUnreported() {
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
        LlmUsageFixtures.started(ledger);

        LlmUsageSummary summary = LlmUsageSummary.of(ledger.snapshot());

        assertThat(summary.callCount()).isEqualTo(2);
        assertThat(summary.inputTokens()).isNull();
        assertThat(summary.outputTokens()).isNull();
    }

    @Test
    @DisplayName("모델 이름만 보고되고 사용량이 없는 호출도 보고되지 않은 호출로 센다")
    void modelNameWithoutTokensIsUnreported() {
        LlmUsageLedger ledger = new LlmUsageLedger();
        ledger.begin().reportModel("gpt-test");

        LlmUsageSummary summary = LlmUsageSummary.of(ledger.snapshot());

        assertThat(ledger.snapshot()).containsExactly(new LlmCallUsage("gpt-test", null, null));
        assertThat(summary.callCount()).isEqualTo(1);
        assertThat(summary.inputTokens()).isNull();
    }

    @Test
    @DisplayName("사용량이 0 으로 보고된 호출은 보고된 것으로 보고 합계에 0 이 더해진다")
    void zeroTokensCountAsReported() {
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 0, 0);

        LlmUsageSummary summary = LlmUsageSummary.of(ledger.snapshot());

        assertThat(summary.inputTokens()).isZero();
        assertThat(summary.outputTokens()).isZero();
    }

    @Test
    @DisplayName("snapshot 은 시점 복사본이라 이후 호출이 쌓여도 바뀌지 않고 수정할 수도 없다")
    void snapshotIsImmutableCopy() {
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 1, 2);

        List<LlmCallUsage> before = ledger.snapshot();
        LlmUsageFixtures.reported(ledger, "gpt-test", 3, 4);

        assertThat(before).hasSize(1);
        assertThat(ledger.snapshot()).hasSize(2);
        assertThatThrownBy(() -> before.add(new LlmCallUsage(null, null, null)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    @DisplayName("여러 스레드가 동시에 호출을 시작하고 보고해도 기록이 빠지지 않는다")
    void concurrentCallsAreAllRecorded() throws Exception {
        int threads = 16;
        LlmUsageLedger ledger = new LlmUsageLedger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (int i = 0; i < threads; i++) {
                pool.submit(() -> {
                    start.await();
                    LlmUsageFixtures.reported(ledger, "gpt-test", 2, 1);
                    return null;
                });
            }
            start.countDown();
        } finally {
            pool.shutdown();
        }
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        LlmUsageSummary summary = LlmUsageSummary.of(ledger.snapshot());
        assertThat(summary.callCount()).isEqualTo(threads);
        assertThat(summary.inputTokens()).isEqualTo(2L * threads);
        assertThat(summary.outputTokens()).isEqualTo((long) threads);
    }

    @Test
    @DisplayName("모델 이름과 토큰 보고가 서로 다른 스레드에서 와도 서로의 값을 지우지 않는다")
    void modelAndTokenReportsDoNotOverwriteEachOther() throws Exception {
        for (int round = 0; round < 200; round++) {
            LlmCall call = new LlmUsageLedger().begin();
            CountDownLatch start = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(2);
            try {
                pool.submit(() -> {
                    start.await();
                    call.reportModel("gpt-test");
                    return null;
                });
                pool.submit(() -> {
                    start.await();
                    call.reportTokens(7, 3);
                    return null;
                });
                start.countDown();
            } finally {
                pool.shutdown();
            }
            assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

            assertThat(call.snapshot()).isEqualTo(new LlmCallUsage("gpt-test", 7, 3));
        }
    }
}
