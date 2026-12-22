package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.chat.ChatMessageResponse;
import com.ssafy.jilpungnodong.dto.chat.ChatSource;
import com.ssafy.jilpungnodong.dto.chat.ChatStreamDelta;
import com.ssafy.jilpungnodong.dto.chat.ChatStreamDone;
import com.ssafy.jilpungnodong.dto.chat.ChatStreamError;
import com.ssafy.jilpungnodong.dto.chat.ChatStreamMeta;
import com.ssafy.jilpungnodong.dto.chat.CreateChatMessageRequest;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecision;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecisionStatus;
import com.ssafy.jilpungnodong.dto.faq.FaqRoutingMetrics;
import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsResult;
import com.ssafy.jilpungnodong.dto.metrics.JevMetrics;
import com.ssafy.jilpungnodong.dto.metrics.LlmUsageSummary;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.FaqSearchResult;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.entity.MetricsStatus;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Scheduler;
import reactor.core.scheduler.Schedulers;
import reactor.util.concurrent.Queues;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 질문을 접수하고 답변을 SSE 로 흘려보낸다. 이벤트는 meta 한 번, delta 여러 번, done 또는 error 한 번 순서이다.
 *
 * 질문은 접수 시 저장하며 답변이 실패해도 남긴다. 답변은 스트림이 끝난 뒤 한 번에 저장하고, 저장이 커밋된 뒤에만 done 을
 * 보낸다. 스트림 전체를 트랜잭션으로 감싸지 않는다(각 저장은 ChatMessageService 가 자체 트랜잭션으로 한다).
 * 연결이 끊기거나 시간이 지나 끝난 스트림의 부분 답변은 저장하지 않는다.
 *
 * 질문을 저장한 뒤부터는 요청마다 chat_metrics 에 지표를 남긴다. 접수할 때 RUNNING 행을 넣고, 요청이 끝나는 경로마다 정확히
 * 한 번 결과(SUCCESS, FAILED, CANCELLED)로 갱신한다. 지표 기록은 실패해도 채팅 응답에 영향을 주지 않는다.
 */
@Slf4j
@Service
public class ChatStreamService {

    /** 제목 작업 전용. 스레드 4개, 스레드마다 대기 100건까지만 받고 넘치면 거절한다. */
    private static final Scheduler ROOM_TITLE_SCHEDULER =
            Schedulers.newBoundedElastic(4, 100, "room-title", 60, true);


    static final int MAX_CONTENT_LENGTH = 2000;
    static final String RESPONSE_TYPE_LLM = "LLM";
    private static final int MAX_CAUSE_DEPTH = 10;

    private final ChatMessageService chatMessageService;
    private final ChatMetricsService chatMetricsService;
    private final ChatRoomTitleService chatRoomTitleService;
    private final ObjectProvider<McpChatService> mcpChatServiceProvider;
    private final FaqService faqService;
    private final FaqAnswerDecisionService faqAnswerDecisionService;
    private final AnswerMode answerMode;
    private final ObjectMapper objectMapper;
    private final Duration idleTimeout;
    private final Duration maxDuration;

    /**
     * McpChatService 는 MCP 클라이언트를 끄면(spring.ai.mcp.client.enabled=false) 없는 빈이라 ObjectProvider 로 받는다.
     * idleTimeout 은 모델 신호(답변 조각) 사이의 최대 간격, maxDuration 은 연결 하나의 최대 유지 시간(최후의 방어선)이다.
     */
    public ChatStreamService(
            ChatMessageService chatMessageService,
            ChatMetricsService chatMetricsService,
            ChatRoomTitleService chatRoomTitleService,
            ObjectProvider<McpChatService> mcpChatServiceProvider,
            FaqService faqService,
            FaqAnswerDecisionService faqAnswerDecisionService,
            ObjectMapper objectMapper,
            @Value("${app.chat.answer-mode:baseline}") AnswerMode answerMode,
            @Value("${app.chat.stream-idle-timeout:60s}") Duration idleTimeout,
            @Value("${app.chat.stream-max-duration:10m}") Duration maxDuration
    ) {
        this.chatMessageService = chatMessageService;
        this.chatMetricsService = chatMetricsService;
        this.chatRoomTitleService = chatRoomTitleService;
        this.mcpChatServiceProvider = mcpChatServiceProvider;
        this.faqService = faqService;
        this.faqAnswerDecisionService = faqAnswerDecisionService;
        this.answerMode = answerMode;
        this.objectMapper = objectMapper;
        this.idleTimeout = idleTimeout;
        this.maxDuration = maxDuration;
    }

    /**
     * 질문을 저장하고 답변 스트림을 연다. 스트림이 시작되기 전의 오류는 예외로 던져 JSON 오류 응답이 된다.
     * 입력 검증, 방 접근 권한 확인, FAQ 판정(optimized 모드일 때만), AI 사용 가능 여부 확인, 질문 저장 순서이므로 그 앞에서
     * 막힌 요청은 질문을 저장하지 않는다. FAQ 가 채택되면 모델을 부르지 않고 FAQ 답변을 같은 스트림으로 보낸다.
     * 스트림을 만드는 중의 예외는 감싸지 않는다(질문은 이미 저장된 뒤이다).
     *
     * 지표는 질문 저장 뒤부터 남긴다. 그 앞에서 막힌 요청과 질문 저장에 실패한 요청은 행을 만들지 않는다. 접수 뒤 스트림이
     * 열리기 전에 예외가 나면 FAILED 로 남기고 예외는 그대로 던진다(500 응답은 그대로이다).
     * 지표의 요청 식별자는 meta 이벤트의 requestId 와 같다.
     */
    public SseEmitter open(Long memberId, long roomId, CreateChatMessageRequest request) {
        long startedNanos = System.nanoTime();
        // PostgreSQL timestamptz 는 마이크로초 정밀도라 미리 맞춰 두면 저장한 값과 읽은 값이 같다.
        Instant acceptedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        validate(roomId, request);
        chatMessageService.validateRoomAccess(memberId, roomId);

        FaqRouting routing = answerMode == AnswerMode.OPTIMIZED ? route(request.content()) : null;
        FaqMatch faq = routing != null ? routing.faq() : null;
        McpChatService mcpChatService = faq == null ? mcpChatServiceProvider.getIfAvailable() : null;
        if (faq == null && mcpChatService == null) {
            throw new BusinessException(ErrorCode.AI_UNAVAILABLE);
        }

        ChatMessageResponse question = chatMessageService.createUserMessage(memberId, roomId, request);
        requestRoomTitle(memberId, roomId, question.messageId(), request.content());
        UUID requestId = UUID.randomUUID();
        MetricsRecorder metrics = new MetricsRecorder(
                requestId, question.messageId(), startedNanos, acceptedAt, faq != null,
                routing != null ? routing.metrics() : null);
        chatMetricsService.start(requestId, question.messageId(), acceptedAt);

        AssistantStream assistant = null;
        try {
            assistant = faq == null
                    ? mcpChatService.stream(roomId, memberId, request.content()) : faqStream(faq);
            String responseType = faq == null ? RESPONSE_TYPE_LLM : SourceItem.TYPE_FAQ;

            SseEmitter emitter = new SseEmitter(maxDuration.toMillis());
            ChatStreamMeta meta = new ChatStreamMeta(requestId.toString(), roomId, question.messageId());
            StreamSession session = new StreamSession(
                    emitter,
                    assistant,
                    metrics,
                    memberId,
                    roomId,
                    question.messageId(),
                    responseType
            );
            session.start(assistant.content(), meta);
            return emitter;
        } catch (RuntimeException exception) {
            metrics.record(MetricsStatus.FAILED, assistant != null ? assistant.usage() : new LlmUsageLedger());
            throw exception;
        }
    }

    /**
     * FAQ 후보를 찾아 판정한다. 채택된 FAQ 가 없거나 중간에 실패하면 faq 는 null 이다. 실패해도 그때까지 알게 된 임베딩
     * 토큰은 지표용으로 남긴다.
     */
    private FaqRouting route(String question) {
        FaqRoutingMetrics searched = null;
        try {
            FaqSearchResult search = faqService.search(question);
            searched = FaqRoutingMetrics.searchOnly(search.embeddingTokens());
            FaqAnswerDecision decision = faqAnswerDecisionService.evaluate(question, search.matches(), null);
            FaqMatch accepted = decision.status() == FaqAnswerDecisionStatus.ACCEPTED ? decision.selectedFaq() : null;
            return new FaqRouting(
                    accepted, FaqRoutingMetrics.of(search.embeddingTokens(), decision, search.matches()));
        } catch (RuntimeException exception) {
            log.warn("FAQ routing failed. Trying LLM path. errorType={}", exception.getClass().getSimpleName());
            return new FaqRouting(null, searched);
        }
    }

    /**
     * 방의 첫 질문이면 제목을 자동으로 붙이도록 백그라운드에 맡긴다. FAQ 경로와 LLM 경로 모두 여기서 한 번만 부른다.
     * 첫 질문인지 확인하는 조회와 제목 모델 호출은 제목 전용 스케줄러에서 하고, 요청 스레드는 예약만 한다.
     * 답변 스트림이 쓰는 공용 boundedElastic 과 스레드를 나눠 쓰지 않으므로 제목 작업이 밀려도 답변은 늦어지지 않는다.
     * 대기열이 차서 예약이 거절돼도 답변 스트림에는 영향을 주지 않는다(제목은 다음 기회에 다시 붙지 않을 뿐이다).
     */
    private void requestRoomTitle(Long memberId, long roomId, Long userMessageId, String content) {
        try {
            ROOM_TITLE_SCHEDULER.schedule(
                    () -> chatRoomTitleService.assignIfFirstQuestion(memberId, roomId, userMessageId, content));
        } catch (RuntimeException exception) {
            log.warn("Scheduling chat room title failed. roomId={}, errorType={}",
                    roomId, exception.getClass().getSimpleName());
        }
    }

    private AssistantStream faqStream(FaqMatch faq) {
        SourceCollector sources = new SourceCollector();
        sources.addAll(List.of(new SourceItem(
                SourceItem.TYPE_FAQ, faq.getFaqId(), SourceItem.FAQ_SOURCE_NAME, faq.getSourceKey(),
                faq.getTitle(), faq.getQuestion(), faq.getAnswer(), null, null, faq.getSimilarity())));
        return new AssistantStream(Flux.just(faq.getAnswer()), sources);
    }

    enum AnswerMode {
        BASELINE, OPTIMIZED
    }

    private record FaqRouting(FaqMatch faq, FaqRoutingMetrics metrics) {
    }

    private void validate(long roomId, CreateChatMessageRequest request) {
        if (roomId <= 0
                || request == null
                || request.content() == null
                || request.content().isBlank()
                || request.content().length() > MAX_CONTENT_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private enum State {
        STREAMING, SAVING, TERMINATED
    }

    /**
     * 요청 하나의 지표를 끝난 결과로 남긴다. 어느 경로로 불려도 요청당 한 번만 기록하고(두 번째부터는 무시), 기록 중의 어떤
     * 실패도 밖으로 던지지 않는다. FAQ 답변으로 응답한 요청은 응답 종류를 FAQ 로 남긴다.
     * optimized 모드의 요청은 FAQ 후보 검색과 판정에서 알게 된 값(판정 점수와 결과, 임베딩 토큰, 판정 호출 수와 토큰)도
     * 함께 남기고, 답변이 FAQ 든 모델이든 같다. baseline 은 이 값을 모두 null 로 둔다.
     * 실패나 취소로 끝나도 그 시점까지 알게 된 값(임베딩 토큰, 판정 값, 이미 보고된 모델 사용량)은 그대로 남긴다.
     * 스트리밍 모델의 사용량은 보통 마지막 청크에서야 보고되므로 중간에 끊기면 그 호출의 토큰은 알 수 없고, 추정하지 않는다.
     * 지연 시간은 open() 에 들어온 때부터 기록 직전까지다(FAQ 판정 시간을 포함한다). 기록 시점에 시작만 하고 끝나지 않은
     * 모델 호출은 사용량 없이 호출 수에만 잡힌다.
     * error 이벤트를 보내고 끝나는 경로만 보낸 ErrorCode 이름을 함께 남기고, 그 밖의 경로는 오류 코드를 null 로 둔다.
     */
    private final class MetricsRecorder {

        private final UUID requestId;
        private final long userMessageId;
        private final long startedNanos;
        private final Instant acceptedAt;
        private final boolean faqAnswer;
        private final FaqRoutingMetrics routing;
        private final AtomicBoolean recorded = new AtomicBoolean();

        MetricsRecorder(
                UUID requestId,
                long userMessageId,
                long startedNanos,
                Instant acceptedAt,
                boolean faqAnswer,
                FaqRoutingMetrics routing
        ) {
            this.requestId = requestId;
            this.userMessageId = userMessageId;
            this.startedNanos = startedNanos;
            this.acceptedAt = acceptedAt;
            this.faqAnswer = faqAnswer;
            this.routing = routing;
        }

        void record(MetricsStatus status, LlmUsageLedger usage) {
            record(status, usage, null);
        }

        /** errorCode 는 error 이벤트로 클라이언트에 보낸 ErrorCode 이름이다. 그 밖의 경로는 null 로 남긴다. */
        void record(MetricsStatus status, LlmUsageLedger usage, String errorCode) {
            if (!recorded.compareAndSet(false, true)) {
                return;
            }

            try {
                long latencyMs = Duration.ofNanos(System.nanoTime() - startedNanos).toMillis();
                LlmUsageSummary summary = LlmUsageSummary.of(usage.snapshot());
                String modelUsage = modelUsageJson(summary);
                ChatMetricsResult result = faqAnswer
                        ? ChatMetricsResult.ofFaq(status, summary, modelUsage, latencyMs, acceptedAt)
                        : ChatMetricsResult.ofLlm(status, summary, modelUsage, latencyMs, acceptedAt);
                chatMetricsService.finish(requestId, userMessageId,
                        result.withRouting(routing, jevMetricsJson()).withErrorCode(errorCode));
            } catch (RuntimeException exception) {
                log.warn("Recording chat metrics failed. requestId={}", requestId, exception);
            }
        }

        private String jevMetricsJson() {
            if (routing == null || routing.status() == null) {
                return null;
            }

            try {
                return objectMapper.writeValueAsString(
                        new JevMetrics(routing.decisionCalls(), routing.decisionTokens()));
            } catch (RuntimeException exception) {
                log.warn("Serializing decision metrics failed. requestId={}", requestId, exception);
                return null;
            }
        }

        private String modelUsageJson(LlmUsageSummary summary) {
            try {
                return objectMapper.writeValueAsString(Map.of("calls", summary.calls()));
            } catch (RuntimeException exception) {
                log.warn("Serializing model usage failed. requestId={}", requestId, exception);
                return null;
            }
        }
    }

    /**
     * 오류나 그 원인 체인에 McpToolUnavailableException 이 있는지 본다. 지금 Spring AI 는 예외를 그대로 전달하지만,
     * 버전이나 중간 연산자가 감싸도 알아보도록 원인을 따라간다. 순환 참조에 대비해 깊이를 제한한다.
     */
    private static boolean isToolUnavailable(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof McpToolUnavailableException) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    /**
     * 요청 하나의 스트림 상태를 들고 있는 구독자. 답변 조각은 publishOn 워커 한 곳에서 순서대로 들어온다.
     *
     * 상태는 STREAMING, SAVING, TERMINATED 순으로만 간다. 정상 종료(onComplete)는 STREAMING 에서 SAVING 으로
     * 넘어가야 저장하고, 연결 끊김이나 타임아웃은 STREAMING 에서 TERMINATED 로 넘어가며 구독을 취소한다. 저장 중에는
     * 끊김이 와도 취소하지 않는다(워커가 인터럽트되면 저장이 깨진다). 종료 이벤트는 상태를 넘긴 쪽만 한 번 보낸다.
     *
     * 지표도 그 상태를 넘긴 쪽이 기록한다. 정상 종료는 답변 저장이 커밋된 뒤 SUCCESS 로(저장 중 연결이 끊겨도 답변은
     * 저장됐으므로 SUCCESS), 오류와 유휴 타임아웃과 빈 답변과 저장 실패는 FAILED 로, 연결 끊김은 CANCELLED 로,
     * emitter 최대 시간 초과는 FAILED 로 남긴다. 기록은 종료 이벤트를 보내기 전에 끝낸다.
     */
    private final class StreamSession extends BaseSubscriber<String> {

        private final SseEmitter emitter;
        private final SourceCollector sources;
        private final LlmUsageLedger usage;
        private final MetricsRecorder metrics;
        private final Long memberId;
        private final long roomId;
        private final long userMessageId;
        private final String responseType;
        private final AtomicReference<State> state = new AtomicReference<>(State.STREAMING);
        private final StringBuilder answer = new StringBuilder();

        StreamSession(
                SseEmitter emitter,
                AssistantStream assistant,
                MetricsRecorder metrics,
                Long memberId,
                long roomId,
                long userMessageId,
                String responseType
        ) {
            this.emitter = emitter;
            this.sources = assistant.sources();
            this.usage = assistant.usage();
            this.metrics = metrics;
            this.memberId = memberId;
            this.roomId = roomId;
            this.userMessageId = userMessageId;
            this.responseType = responseType;
        }

        /**
         * emitter 콜백은 구독보다 먼저 등록한다. meta 는 핸들러가 붙기 전에 보내도 emitter 가 버퍼링했다가 내보낸다.
         * 도구 목록 조회가 블로킹이라 구독은 별도 스레드에서 하고, 조각 사이 간격이 idleTimeout 을 넘으면 오류로 끝낸다.
         */
        void start(Flux<String> content, ChatStreamMeta meta) {
            emitter.onTimeout(this::onEmitterTimeout);
            emitter.onCompletion(() -> abandon(MetricsStatus.CANCELLED));
            emitter.onError(error -> abandon(MetricsStatus.CANCELLED));

            if (!send("meta", meta)) {
                // 컨버터 오류처럼 컨테이너 알림이 없는 실패에 대비해 직접 닫는다. IO 실패 뒤에 불려도 이미 끝난 응답이라 무해하다.
                abandon(MetricsStatus.CANCELLED);
                complete();
                return;
            }

            content.subscribeOn(Schedulers.boundedElastic())
                    .timeout(idleTimeout)
                    .publishOn(Schedulers.boundedElastic(), true, Queues.SMALL_BUFFER_SIZE)
                    .subscribe(this);
        }

        @Override
        protected void hookOnNext(String text) {
            if (text.isEmpty() || state.get() != State.STREAMING) {
                return;
            }

            answer.append(text);
            if (!send("delta", new ChatStreamDelta(text))) {
                // 컨버터 오류처럼 컨테이너 알림이 없는 실패에 대비해 직접 닫는다. IO 실패 뒤에 불려도 이미 끝난 응답이라 무해하다.
                abandon(MetricsStatus.CANCELLED);
                complete();
            }
        }

        @Override
        protected void hookOnError(Throwable error) {
            if (!state.compareAndSet(State.STREAMING, State.TERMINATED)) {
                return;
            }

            log.warn("Chat stream failed. roomId={}, userMessageId={}", roomId, userMessageId, error);
            ChatStreamError payload = isToolUnavailable(error)
                    ? ChatStreamError.toolUnavailable()
                    : ChatStreamError.of(ErrorCode.AI_UNAVAILABLE);
            metrics.record(MetricsStatus.FAILED, usage, payload.errorCode());
            finish("error", payload);
        }

        @Override
        protected void hookOnComplete() {
            if (!state.compareAndSet(State.STREAMING, State.SAVING)) {
                return;
            }

            String text = answer.toString();
            if (text.isBlank()) {
                log.warn("Chat stream ended without answer. roomId={}, userMessageId={}", roomId, userMessageId);
                metrics.record(MetricsStatus.FAILED, usage, ErrorCode.AI_UNAVAILABLE.name());
                finish("error", ChatStreamError.of(ErrorCode.AI_UNAVAILABLE));
                return;
            }

            ChatStreamDone done;
            try {
                List<ChatSource> items = sources.snapshot().stream().map(ChatSource::from).toList();
                JsonNode sourcesJson = objectMapper.valueToTree(items);
                ChatMessageResponse saved = chatMessageService.createAssistantMessage(
                        memberId, roomId, userMessageId, text, sourcesJson);
                done = new ChatStreamDone(saved.messageId(), responseType, items);
            } catch (RuntimeException exception) {
                // 스트리밍 중 방이 삭제된 경우처럼 예상 가능한 업무 오류는 스택트레이스 없이 남긴다.
                // 이벤트의 errorCode 는 둘 다 INTERNAL_ERROR 이다(스트림 중 그 밖의 실패는 INTERNAL_ERROR 로 정한 명세).
                if (exception instanceof BusinessException business) {
                    log.warn("Saving chat answer failed. roomId={}, userMessageId={}, errorCode={}",
                            roomId, userMessageId, business.getErrorCode());
                } else {
                    log.error("Saving chat answer failed. roomId={}, userMessageId={}",
                            roomId, userMessageId, exception);
                }
                metrics.record(MetricsStatus.FAILED, usage, ErrorCode.INTERNAL_ERROR.name());
                finish("error", ChatStreamError.of(ErrorCode.INTERNAL_ERROR));
                return;
            }

            // 답변 저장이 커밋된 뒤에 지표를 갱신하고 done 을 보낸다. 지표 기록이 실패해도 답변과 done 은 그대로이다.
            metrics.record(MetricsStatus.SUCCESS, usage);
            finish("done", done);
        }

        /**
         * 연결이 끊겼거나 타임아웃이 난 스트림을 버린다. STREAMING 일 때만 구독을 취소하고 부분 답변은 저장하지 않는다.
         * 지표는 구독을 취소한 뒤에 남긴다. 컨테이너 스레드에서 DB 를 기다리지 않도록 별도 스레드로 넘긴다.
         */
        private void abandon(MetricsStatus status) {
            if (state.compareAndSet(State.STREAMING, State.TERMINATED)) {
                dispose();
                recordAsync(status);
            }
        }

        private void recordAsync(MetricsStatus status) {
            try {
                Schedulers.boundedElastic().schedule(() -> metrics.record(status, usage));
            } catch (RuntimeException exception) {
                log.warn("Scheduling chat metrics failed. userMessageId={}", userMessageId, exception);
            }
        }

        /**
         * emitter 최대 시간이 지났다. 이벤트는 보내지 않고 연결만 닫는다(오류 이벤트는 유휴 타임아웃의 몫이다).
         * 서버가 시간 제한으로 끊은 것이라 연결 끊김(CANCELLED)이 아니라 FAILED 로 남긴다.
         */
        private void onEmitterTimeout() {
            abandon(MetricsStatus.FAILED);
            complete();
        }

        /**
         * 종료 이벤트를 보내고 연결을 닫는다. complete() 가 부르는 onCompletion 콜백이 다시 들어와도 아무 일도 하지
         * 않도록 먼저 TERMINATED 로 바꾼다. 이미 끊긴 연결이라 전송이 실패해도 삼킨다.
         */
        private void finish(String event, Object payload) {
            state.set(State.TERMINATED);
            send(event, payload);
            complete();
        }

        private boolean send(String event, Object payload) {
            try {
                emitter.send(SseEmitter.event().name(event).data(payload, MediaType.APPLICATION_JSON));
                return true;
            } catch (IOException | IllegalStateException exception) {
                log.debug("SSE send failed. event={}, roomId={}", event, roomId, exception);
                return false;
            }
        }

        private void complete() {
            try {
                emitter.complete();
            } catch (RuntimeException exception) {
                log.debug("SSE complete failed. roomId={}", roomId, exception);
            }
        }
    }
}
