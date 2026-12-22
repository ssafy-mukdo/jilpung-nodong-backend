package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.evaluation.EvaluationCompareRequest;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationDetail;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationPage;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationStatus;
import com.ssafy.jilpungnodong.entity.ChatEvaluation;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.ChatEvaluationMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class AdminEvaluationService {

    private static final Instant MIN_CURSOR_TIME = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_CURSOR_TIME = Instant.parse("9999-12-31T23:59:59Z");

    private final ChatRoomService chatRooms;
    private final EvaluationRunner runner;
    private final ChatEvaluationMapper mapper;
    private final ObjectMapper json;
    private final EvaluationCostCalculator costCalculator;

    // 모델 실행 중 DB 트랜잭션을 열어 두지 않는다. 두 결과를 하나의 INSERT로 저장한다.
    public EvaluationDetail compare(long memberId, EvaluationCompareRequest request) {
        long roomId = request.roomId();
        chatRooms.get(memberId, roomId);

        UUID evaluationId = UUID.randomUUID();
        Instant createdAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        String content = request.content();
        EvaluationResult baseline = run(roomId, memberId, content, false);
        EvaluationResult optimized = run(roomId, memberId, content, true);

        ChatEvaluation row = new ChatEvaluation(evaluationId, memberId, content,
                serialize(baseline), serialize(optimized), createdAt);
        if (mapper.insert(row) != 1) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
        return toDetail(row, baseline, optimized);
    }

    public EvaluationDetail detail(long memberId, UUID evaluationId) {
        ChatEvaluation row = mapper.findByIdAndMemberId(evaluationId, memberId)
                .orElseThrow(() -> new BusinessException(ErrorCode.EVALUATION_NOT_FOUND));
        return toDetail(row, deserialize(row.baselineResult()), deserialize(row.optimizedResult()));
    }

    public EvaluationPage list(long memberId, String cursor, int size) {
        if (size < 1 || size > 100) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        Cursor decoded = decodeCursor(cursor);
        List<ChatEvaluation> rows = mapper.findByMemberId(memberId,
                decoded == null ? null : decoded.createdAt(),
                decoded == null ? null : decoded.evaluationId(), size + 1);
        boolean hasNext = rows.size() > size;
        List<ChatEvaluation> page = hasNext ? rows.subList(0, size) : rows;
        String nextCursor = hasNext ? encodeCursor(page.getLast()) : null;
        return new EvaluationPage(page.stream().map(this::toItem).toList(), hasNext, nextCursor);
    }

    private EvaluationResult run(long roomId, long memberId, String content, boolean optimized) {
        long started = System.nanoTime();
        try {
            return Objects.requireNonNull(runner.run(roomId, memberId, content, optimized));
        } catch (RuntimeException exception) {
            log.warn("평가 답변 실행 실패: optimized={}, cause={}", optimized, exception.getClass().getSimpleName());
            return EvaluationResult.failure(ErrorCode.AI_UNAVAILABLE, (System.nanoTime() - started) / 1_000_000);
        }
    }

    private EvaluationPage.Item toItem(ChatEvaluation row) {
        EvaluationResult baseline = deserialize(row.baselineResult());
        EvaluationResult optimized = deserialize(row.optimizedResult());
        return new EvaluationPage.Item(row.evaluationId(), row.createdAt(), row.question(),
                status(baseline, optimized), optimized.responseType());
    }

    private EvaluationDetail toDetail(ChatEvaluation row, EvaluationResult baseline, EvaluationResult optimized) {
        // 비용은 저장하지 않는다. 저장된 값이 있어도 무시하고 현재 단가로 다시 계산한다.
        baseline = baseline.withCost(costCalculator.cost(baseline, false));
        optimized = optimized.withCost(costCalculator.cost(optimized, true));
        EvaluationStatus status = status(baseline, optimized);
        EvaluationDetail.Comparison comparison = status == EvaluationStatus.SUCCESS
                ? compareMetrics(baseline, optimized)
                : new EvaluationDetail.Comparison(null, null, null, null, null);
        return new EvaluationDetail(row.evaluationId(), row.createdAt(), row.question(), status,
                baseline, optimized, comparison);
    }

    private EvaluationStatus status(EvaluationResult baseline, EvaluationResult optimized) {
        if (baseline.status() != optimized.status()) {
            return EvaluationStatus.PARTIAL;
        }
        return baseline.status() == EvaluationResult.Status.SUCCESS
                ? EvaluationStatus.SUCCESS : EvaluationStatus.FAILED;
    }

    private EvaluationDetail.Comparison compareMetrics(EvaluationResult baseline, EvaluationResult optimized) {
        Integer saved = baseline.llmCallCount() == null || optimized.llmCallCount() == null
                ? null : baseline.llmCallCount() - optimized.llmCallCount();
        EvaluationCostCalculator.Savings savings = costCalculator.savings(baseline.cost(), optimized.cost());
        return new EvaluationDetail.Comparison(saved,
                reductionPct(totalTokens(baseline), totalTokens(optimized)),
                reductionPct(baseline.latencyMs(), optimized.latencyMs()),
                savings.costSavedUsd(), savings.costReductionPct());
    }

    private Double totalTokens(EvaluationResult result) {
        return result.inputTokens() == null || result.outputTokens() == null
                ? null : (double) result.inputTokens() + result.outputTokens();
    }

    private Double reductionPct(Number baseline, Number optimized) {
        if (baseline == null || optimized == null || baseline.doubleValue() == 0) {
            return null;
        }
        double before = baseline.doubleValue();
        return (before - optimized.doubleValue()) / before * 100;
    }

    private String serialize(EvaluationResult result) {
        return json.writeValueAsString(result);
    }

    private EvaluationResult deserialize(String value) {
        return json.readValue(value, EvaluationResult.class);
    }

    private Cursor decodeCursor(String cursor) {
        if (cursor == null) {
            return null;
        }
        if (cursor.isEmpty() || cursor.length() > 1024) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        try {
            Cursor decoded = json.readValue(Base64.getUrlDecoder().decode(cursor), Cursor.class);
            if (decoded == null || decoded.evaluationId() == null || decoded.createdAt() == null
                    || decoded.createdAt().isBefore(MIN_CURSOR_TIME)
                    || decoded.createdAt().isAfter(MAX_CURSOR_TIME)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            return decoded;
        } catch (JacksonException | IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private String encodeCursor(ChatEvaluation row) {
        byte[] value = json.writeValueAsBytes(new Cursor(row.createdAt(), row.evaluationId()));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(value);
    }

    private record Cursor(Instant createdAt, UUID evaluationId) {
    }
}
