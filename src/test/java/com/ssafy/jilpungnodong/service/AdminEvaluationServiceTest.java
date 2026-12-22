package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.evaluation.EvaluationCompareRequest;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationDetail;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationPage;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationStatus;
import com.ssafy.jilpungnodong.entity.ChatEvaluation;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.ChatEvaluationMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AdminEvaluationServiceTest {

    private static final long MEMBER = 11;
    private static final long ROOM = 25;
    private static final String QUESTION = "질문";

    private final ChatRoomService rooms = mock(ChatRoomService.class);
    private final EvaluationRunner runner = mock(EvaluationRunner.class);
    private final ChatEvaluationMapper mapper = mock(ChatEvaluationMapper.class);
    private final JsonMapper json = JsonMapper.builder().build();
    private final EvaluationCostCalculator calculator = new EvaluationCostCalculator(
            new ModelPricingProperties(Map.of(
                    "gpt-4.1-mini", rate("0.40", "1.60"),
                    "text-embedding-3-small", rate("0.02", "0"),
                    "gemini-decision-1", rate("0.10", "0"))),
            "gpt-4.1-mini", "text-embedding-3-small", "gemini-decision-1");
    private final AdminEvaluationService service =
            new AdminEvaluationService(rooms, runner, mapper, json, calculator);

    @Test
    void savesPartialWhenOneRunnerThrowsAndStillRunsTheOtherMode() {
        when(runner.run(ROOM, MEMBER, QUESTION, false)).thenThrow(new IllegalStateException());
        when(runner.run(ROOM, MEMBER, QUESTION, true)).thenReturn(success(100L, 30L, 2));
        when(mapper.insert(any())).thenReturn(1);

        EvaluationDetail detail = service.compare(MEMBER, new EvaluationCompareRequest(ROOM, QUESTION));

        assertThat(detail.status()).isEqualTo(EvaluationStatus.PARTIAL);
        assertThat(detail.baseline().errorCode()).isEqualTo("AI_UNAVAILABLE");
        assertThat(detail.optimized().answer()).isEqualTo("답변");
        assertThat(detail.comparison()).isEqualTo(new EvaluationDetail.Comparison(null, null, null, null, null));
        assertThat(detail.baseline().cost()).isNull();
        assertThat(detail.optimized().cost()).isNotNull();
        ArgumentCaptor<ChatEvaluation> row = ArgumentCaptor.forClass(ChatEvaluation.class);
        verify(mapper).insert(row.capture());
        assertThat(json.readValue(row.getValue().baselineResult(), EvaluationResult.class)).isEqualTo(detail.baseline());
        assertThat(json.readValue(row.getValue().optimizedResult(), EvaluationResult.class))
                .isEqualTo(detail.optimized().withCost(null));
    }

    @Test
    void computesReductionsForMeasuredValuesWithNonzeroBaselines() {
        EvaluationResult baseline = success(40L, null, 2);
        EvaluationResult optimized = success(50L, 30L, 2);
        ChatEvaluation row = row(baseline, optimized);
        when(mapper.findByIdAndMemberId(row.evaluationId(), MEMBER)).thenReturn(Optional.of(row));
        EvaluationDetail detail = service.detail(MEMBER, row.evaluationId());

        assertThat(detail.comparison()).isEqualTo(new EvaluationDetail.Comparison(0, null, -25.0, null, null));

        ChatEvaluation zero = row(success(0L, 0L, 0), optimized);
        when(mapper.findByIdAndMemberId(zero.evaluationId(), MEMBER)).thenReturn(Optional.of(zero));
        assertThat(service.detail(MEMBER, zero.evaluationId()).comparison())
                .isEqualTo(new EvaluationDetail.Comparison(-2, null, null, null, null));
        verifyNoInteractions(runner);
    }

    @Test
    void pagesByTimestampAndIdAndKeepsFailedRunsInHistory() {
        EvaluationResult failure = EvaluationResult.failure(ErrorCode.TOOL_UNAVAILABLE, 50L);
        ChatEvaluation first = row(failure, failure);
        ChatEvaluation next = row(success(35L, 75L, 1), failure);
        when(mapper.findByMemberId(MEMBER, null, null, 2)).thenReturn(List.of(first, next));
        when(mapper.findByMemberId(MEMBER, first.createdAt(), first.evaluationId(), 2)).thenReturn(List.of(next));

        EvaluationPage page = service.list(MEMBER, null, 1);
        assertThat(page.hasNext()).isTrue();
        assertThat(page.content()).containsExactly(new EvaluationPage.Item(first.evaluationId(), first.createdAt(),
                QUESTION, EvaluationStatus.FAILED, null));
        EvaluationPage remaining = service.list(MEMBER, page.nextCursor(), 1);
        assertThat(remaining.hasNext()).isFalse();
        assertThat(remaining.nextCursor()).isNull();
        assertThat(remaining.content()).containsExactly(new EvaluationPage.Item(next.evaluationId(), next.createdAt(),
                QUESTION, EvaluationStatus.PARTIAL, null));
        verifyNoInteractions(runner);
    }

    @Test
    void calculatesCostForStoredRowsThatHaveNoCostKey() {
        // 비용 필드가 생기기 전에 저장된 행에는 cost 키가 없다.
        ChatEvaluation row = row("""
                {"status":"SUCCESS","responseType":"LLM","answer":"답변","sources":[],"latencyMs":8000,
                 "llmCallCount":2,"inputTokens":1830,"outputTokens":412,"faq":null,"errorCode":null}
                """, """
                {"status":"SUCCESS","responseType":"FAQ","answer":"FAQ 답변","sources":[],"latencyMs":1200,
                 "llmCallCount":0,"inputTokens":0,"outputTokens":0,"errorCode":null,
                 "faq":{"topSimilarity":0.86,"selectedFaqId":19,"decisionStatus":"ACCEPTED","decisionScore":0.95,
                        "decisionCalls":1,"decisionTokens":310,"embeddingTokens":96}}
                """);
        when(mapper.findByIdAndMemberId(row.evaluationId(), MEMBER)).thenReturn(Optional.of(row));

        EvaluationDetail detail = service.detail(MEMBER, row.evaluationId());

        assertThat(detail.baseline().cost().totalCostUsd()).isEqualTo(new BigDecimal("0.00139120"));
        assertThat(detail.optimized().cost().totalCostUsd()).isEqualTo(new BigDecimal("0.00003292"));
        assertThat(detail.optimized().cost().models()).extracting(EvaluationResult.ModelCost::role)
                .containsExactly(EvaluationResult.Role.DECISION, EvaluationResult.Role.EMBEDDING);
        assertThat(detail.comparison().costSavedUsd()).isEqualTo(new BigDecimal("0.00135828"));
        assertThat(detail.comparison().costReductionPct()).isCloseTo(0.00135828 / 0.00139120 * 100, within(1e-9));
    }

    @Test
    void ignoresAStoredCostAndRecalculatesIt() {
        EvaluationResult stale = success(40L, 1830L, 2).withCost(
                new EvaluationResult.Cost("USD", new BigDecimal("999"), true, List.of()));
        ChatEvaluation row = row(stale, stale);
        when(mapper.findByIdAndMemberId(row.evaluationId(), MEMBER)).thenReturn(Optional.of(row));

        EvaluationDetail detail = service.detail(MEMBER, row.evaluationId());

        assertThat(detail.baseline().cost().totalCostUsd()).isEqualTo(new BigDecimal("0.00073200"));
        assertThat(detail.baseline().cost().hasUnpricedModel()).isFalse();
    }

    @Test
    void returnsTheSameCostFromCompareAndDetailWithoutStoringIt() {
        when(runner.run(ROOM, MEMBER, QUESTION, false)).thenReturn(success(100L, 1830L, 2));
        when(runner.run(ROOM, MEMBER, QUESTION, true)).thenReturn(new EvaluationResult(
                EvaluationResult.Status.SUCCESS, "LLM", "답변", List.of(), 120L, 2, 1830L, 0L,
                new EvaluationResult.Faq(0.7, null, "REJECTED", 0.05, 3, 930L, 96L), null, null));
        when(mapper.insert(any())).thenReturn(1);

        EvaluationDetail compared = service.compare(MEMBER, new EvaluationCompareRequest(ROOM, QUESTION));

        ArgumentCaptor<ChatEvaluation> captor = ArgumentCaptor.forClass(ChatEvaluation.class);
        verify(mapper).insert(captor.capture());
        ChatEvaluation saved = captor.getValue();
        assertThat(json.readValue(saved.baselineResult(), EvaluationResult.class).cost()).isNull();
        assertThat(json.readValue(saved.optimizedResult(), EvaluationResult.class).cost()).isNull();
        assertThat(saved.baselineResult() + saved.optimizedResult()).doesNotContain("costUsd", "totalCostUsd");

        when(mapper.findByIdAndMemberId(saved.evaluationId(), MEMBER)).thenReturn(Optional.of(saved));
        EvaluationDetail reloaded = service.detail(MEMBER, saved.evaluationId());

        assertThat(compared.baseline().cost()).isNotNull().isEqualTo(reloaded.baseline().cost());
        assertThat(compared.optimized().cost()).isNotNull().isEqualTo(reloaded.optimized().cost());
        assertThat(compared.comparison()).isEqualTo(reloaded.comparison());
        // FAQ 가 기각되면 판정과 임베딩 비용만큼 optimized 가 더 비싸다.
        assertThat(compared.comparison().costSavedUsd()).isEqualTo(new BigDecimal("-0.00009492"));
        assertThat(compared.comparison().costReductionPct())
                .isCloseTo(-0.00009492 / 0.00073200 * 100, within(1e-9));
    }

    @Test
    void marksOnlyTheOptimizedEmbeddingUnknownWithoutFaqMetrics() {
        ChatEvaluation row = row(success(100L, 1830L, 2), success(120L, 1830L, 2));
        when(mapper.findByIdAndMemberId(row.evaluationId(), MEMBER)).thenReturn(Optional.of(row));

        EvaluationDetail detail = service.detail(MEMBER, row.evaluationId());

        assertThat(detail.baseline().cost().models()).extracting(EvaluationResult.ModelCost::role)
                .containsExactly(EvaluationResult.Role.ANSWER);
        assertThat(detail.baseline().cost().hasUnpricedModel()).isFalse();
        assertThat(detail.optimized().cost().models()).extracting(EvaluationResult.ModelCost::role)
                .containsExactly(EvaluationResult.Role.ANSWER, EvaluationResult.Role.EMBEDDING);
        assertThat(detail.optimized().cost().hasUnpricedModel()).isTrue();
        assertThat(detail.comparison().costSavedUsd()).isNull();
        assertThat(detail.comparison().costReductionPct()).isNull();
    }

    private ChatEvaluation row(EvaluationResult baseline, EvaluationResult optimized) {
        return row(json.writeValueAsString(baseline), json.writeValueAsString(optimized));
    }

    private ChatEvaluation row(String baselineJson, String optimizedJson) {
        return new ChatEvaluation(UUID.randomUUID(), MEMBER, QUESTION, baselineJson, optimizedJson,
                Instant.parse("2026-12-22T03:00:00.123456Z"));
    }

    private static ModelPricingProperties.Rate rate(String input, String output) {
        return new ModelPricingProperties.Rate(new BigDecimal(input), new BigDecimal(output));
    }

    private EvaluationResult success(long latencyMs, Long tokens, int calls) {
        return new EvaluationResult(EvaluationResult.Status.SUCCESS, "LLM", "답변", List.of(), latencyMs,
                calls, tokens, 0L, null, null, null);
    }
}
