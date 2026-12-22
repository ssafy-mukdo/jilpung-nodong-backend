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

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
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
    private final AdminEvaluationService service = new AdminEvaluationService(rooms, runner, mapper, json);

    @Test
    void savesPartialWhenOneRunnerThrowsAndStillRunsTheOtherMode() {
        when(runner.run(ROOM, MEMBER, QUESTION, false)).thenThrow(new IllegalStateException());
        when(runner.run(ROOM, MEMBER, QUESTION, true)).thenReturn(success(100L, 30L, 2));
        when(mapper.insert(any())).thenReturn(1);

        EvaluationDetail detail = service.compare(MEMBER, new EvaluationCompareRequest(ROOM, QUESTION));

        assertThat(detail.status()).isEqualTo(EvaluationStatus.PARTIAL);
        assertThat(detail.baseline().errorCode()).isEqualTo("AI_UNAVAILABLE");
        assertThat(detail.optimized().answer()).isEqualTo("답변");
        assertThat(detail.comparison()).isEqualTo(new EvaluationDetail.Comparison(null, null, null));
        ArgumentCaptor<ChatEvaluation> row = ArgumentCaptor.forClass(ChatEvaluation.class);
        verify(mapper).insert(row.capture());
        assertThat(json.readValue(row.getValue().baselineResult(), EvaluationResult.class)).isEqualTo(detail.baseline());
        assertThat(json.readValue(row.getValue().optimizedResult(), EvaluationResult.class)).isEqualTo(detail.optimized());
    }

    @Test
    void computesReductionsForMeasuredValuesWithNonzeroBaselines() {
        EvaluationResult baseline = success(40L, null, 2);
        EvaluationResult optimized = success(50L, 30L, 2);
        ChatEvaluation row = row(baseline, optimized);
        when(mapper.findByIdAndMemberId(row.evaluationId(), MEMBER)).thenReturn(Optional.of(row));
        EvaluationDetail detail = service.detail(MEMBER, row.evaluationId());

        assertThat(detail.comparison()).isEqualTo(new EvaluationDetail.Comparison(0, null, -25.0));

        ChatEvaluation zero = row(success(0L, 0L, 0), optimized);
        when(mapper.findByIdAndMemberId(zero.evaluationId(), MEMBER)).thenReturn(Optional.of(zero));
        assertThat(service.detail(MEMBER, zero.evaluationId()).comparison())
                .isEqualTo(new EvaluationDetail.Comparison(-2, null, null));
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

    private ChatEvaluation row(EvaluationResult baseline, EvaluationResult optimized) {
        return new ChatEvaluation(UUID.randomUUID(), MEMBER, QUESTION, json.writeValueAsString(baseline),
                json.writeValueAsString(optimized), Instant.parse("2026-12-22T03:00:00.123456Z"));
    }

    private EvaluationResult success(long latencyMs, Long tokens, int calls) {
        return new EvaluationResult(EvaluationResult.Status.SUCCESS, "LLM", "답변", List.of(), latencyMs,
                calls, tokens, 0L, null, null);
    }
}
