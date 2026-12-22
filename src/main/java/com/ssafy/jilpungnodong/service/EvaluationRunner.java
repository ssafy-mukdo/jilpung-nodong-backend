package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.chat.ChatSource;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult;
import com.ssafy.jilpungnodong.dto.faq.FaqRoutingMetrics;
import com.ssafy.jilpungnodong.dto.metrics.LlmUsageSummary;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.service.ChatAnswerService.FaqRouting;
import com.ssafy.jilpungnodong.service.ChatAnswerService.PreparedAnswer;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Slf4j
@Service
public class EvaluationRunner {

    private static final Duration MODE_TIMEOUT = Duration.ofSeconds(60);

    private final ChatAnswerService chatAnswerService;
    private final Duration timeout;

    @Autowired
    public EvaluationRunner(ChatAnswerService chatAnswerService) {
        this(chatAnswerService, MODE_TIMEOUT);
    }

    EvaluationRunner(ChatAnswerService chatAnswerService, Duration timeout) {
        this.chatAnswerService = chatAnswerService;
        this.timeout = timeout;
    }

    /**
     * 접근 권한을 확인한 방에서 질문 하나로 답변을 생성한다. 제한 시간에는 FAQ 검색과 판정, 도구 조회도 포함된다.
     */
    public EvaluationResult run(long roomId, long memberId, String content, boolean optimized) {
        long startedAt = System.nanoTime();
        AtomicReference<PreparedAnswer> prepared = new AtomicReference<>();
        AtomicReference<AssistantStream> stream = new AtomicReference<>();
        try {
            return Mono.fromCallable(() -> chatAnswerService.prepare(content, optimized))
                    .doOnNext(prepared::set)
                    .flatMap(answer -> Mono.fromCallable(() -> answer.stream(roomId, memberId, content)))
                    .doOnNext(stream::set)
                    .flatMap(assistant -> assistant.content()
                            .collect(StringBuilder::new, StringBuilder::append)
                            .map(StringBuilder::toString))
                    .map(answer -> success(answer, prepared.get(), stream.get(), startedAt))
                    .subscribeOn(Schedulers.boundedElastic())
                    .block(timeout);
        } catch (RuntimeException exception) {
            ErrorCode errorCode = ChatAnswerService.streamErrorCode(exception);
            log.warn("Evaluation answer failed. roomId={}, optimized={}, errorCode={}, errorType={}",
                    roomId, optimized, errorCode, exception.getClass().getSimpleName());
            return failure(prepared.get(), stream.get(), startedAt, errorCode);
        }
    }

    private static EvaluationResult success(
            String answer, PreparedAnswer prepared, AssistantStream stream, long startedAt
    ) {
        if (answer.isBlank()) {
            throw new BusinessException(ErrorCode.AI_UNAVAILABLE);
        }

        List<ChatSource> sources = stream.sources().snapshot().stream().map(ChatSource::from).toList();
        LlmUsageSummary usage = LlmUsageSummary.of(stream.usage().snapshot());
        return new EvaluationResult(
                EvaluationResult.Status.SUCCESS, prepared.responseType(), answer, sources,
                elapsedMillis(startedAt), usage.callCount(),
                prepared.isFaq() ? Long.valueOf(0L) : usage.inputTokens(),
                prepared.isFaq() ? Long.valueOf(0L) : usage.outputTokens(),
                faqMetrics(prepared), null, null);
    }

    private static EvaluationResult failure(
            PreparedAnswer prepared, AssistantStream stream, long startedAt, ErrorCode errorCode
    ) {
        LlmUsageSummary usage = stream == null ? null : LlmUsageSummary.of(stream.usage().snapshot());
        return new EvaluationResult(
                EvaluationResult.Status.FAILED, null, null, List.of(), elapsedMillis(startedAt),
                usage == null ? null : usage.callCount(),
                usage == null ? null : usage.inputTokens(),
                usage == null ? null : usage.outputTokens(),
                faqMetrics(prepared), errorCode.name(), null);
    }

    private static EvaluationResult.Faq faqMetrics(PreparedAnswer prepared) {
        FaqRouting routing = prepared == null ? null : prepared.routing();
        if (routing == null || routing.metrics() == null) {
            return null;
        }

        FaqRoutingMetrics metrics = routing.metrics();
        return new EvaluationResult.Faq(
                routing.topSimilarity(), routing.faq() == null ? null : routing.faq().getFaqId(),
                metrics.status() == null ? null : metrics.status().name(), routing.decisionScore(),
                metrics.status() == null ? null : metrics.decisionCalls(),
                metrics.decisionTokens(), metrics.embeddingTokens());
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
