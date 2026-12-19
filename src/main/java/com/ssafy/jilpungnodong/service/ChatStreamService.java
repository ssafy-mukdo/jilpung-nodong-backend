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
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Flux;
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
 */
@Slf4j
@Service
public class ChatStreamService {

    static final int MAX_CONTENT_LENGTH = 2000;
    static final String RESPONSE_TYPE_LLM = "LLM";

    private final ChatMessageService chatMessageService;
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
            ObjectProvider<McpChatService> mcpChatServiceProvider,
            FaqService faqService,
            FaqAnswerDecisionService faqAnswerDecisionService,
            ObjectMapper objectMapper,
            @Value("${app.chat.answer-mode:baseline}") AnswerMode answerMode,
            @Value("${app.chat.stream-idle-timeout:60s}") Duration idleTimeout,
            @Value("${app.chat.stream-max-duration:10m}") Duration maxDuration
    ) {
        this.chatMessageService = chatMessageService;
        this.mcpChatServiceProvider = mcpChatServiceProvider;
        this.faqService = faqService;
        this.faqAnswerDecisionService = faqAnswerDecisionService;
        this.answerMode = answerMode;
        this.objectMapper = objectMapper;
        this.idleTimeout = idleTimeout;
        this.maxDuration = maxDuration;
    }

    public SseEmitter open(Long memberId, long roomId, CreateChatMessageRequest request) {
        validate(roomId, request);
        chatMessageService.validateRoomAccess(memberId, roomId);

        FaqMatch faq = answerMode == AnswerMode.OPTIMIZED ? findAcceptedFaq(request.content()) : null;
        McpChatService mcpChatService = faq == null ? mcpChatServiceProvider.getIfAvailable() : null;
        if (faq == null && mcpChatService == null) {
            throw new BusinessException(ErrorCode.AI_UNAVAILABLE);
        }

        ChatMessageResponse question = chatMessageService.createUserMessage(memberId, roomId, request);
        AssistantStream assistant = faq == null
                ? mcpChatService.stream(roomId, memberId, request.content()) : faqStream(faq);
        String responseType = faq == null ? RESPONSE_TYPE_LLM : SourceItem.TYPE_FAQ;

        SseEmitter emitter = new SseEmitter(maxDuration.toMillis());
        ChatStreamMeta meta = new ChatStreamMeta(UUID.randomUUID().toString(), roomId, question.messageId());
        StreamSession session = new StreamSession(
                emitter, assistant.sources(), memberId, roomId, question.messageId(), responseType);
        session.start(assistant.content(), meta);
        return emitter;
    }

    private FaqMatch findAcceptedFaq(String question) {
        try {
            FaqAnswerDecision decision = faqAnswerDecisionService.evaluate(question, faqService.search(question), null);
            return decision.status() == FaqAnswerDecisionStatus.ACCEPTED ? decision.selectedFaq() : null;
        } catch (RuntimeException exception) {
            log.warn("FAQ routing failed. Trying LLM path. errorType={}", exception.getClass().getSimpleName());
            return null;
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
     * 요청 하나의 스트림 상태를 들고 있는 구독자. 답변 조각은 publishOn 워커 한 곳에서 순서대로 들어온다.
     *
     * 상태는 STREAMING, SAVING, TERMINATED 순으로만 간다. 정상 종료(onComplete)는 STREAMING 에서 SAVING 으로
     * 넘어가야 저장하고, 연결 끊김이나 타임아웃은 STREAMING 에서 TERMINATED 로 넘어가며 구독을 취소한다. 저장 중에는
     * 끊김이 와도 취소하지 않는다(워커가 인터럽트되면 저장이 깨진다). 종료 이벤트는 상태를 넘긴 쪽만 한 번 보낸다.
     */
    private final class StreamSession extends BaseSubscriber<String> {

        private final SseEmitter emitter;
        private final SourceCollector sources;
        private final Long memberId;
        private final long roomId;
        private final long userMessageId;
        private final String responseType;
        private final AtomicReference<State> state = new AtomicReference<>(State.STREAMING);
        private final StringBuilder answer = new StringBuilder();

        StreamSession(
                SseEmitter emitter, SourceCollector sources, Long memberId,
                long roomId, long userMessageId, String responseType
        ) {
            this.emitter = emitter;
            this.sources = sources;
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
            emitter.onCompletion(this::abandon);
            emitter.onError(error -> abandon());

            if (!send("meta", meta)) {
                // 컨버터 오류처럼 컨테이너 알림이 없는 실패에 대비해 직접 닫는다. IO 실패 뒤에 불려도 이미 끝난 응답이라 무해하다.
                abandon();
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
                abandon();
                complete();
            }
        }

        @Override
        protected void hookOnError(Throwable error) {
            if (!state.compareAndSet(State.STREAMING, State.TERMINATED)) {
                return;
            }

            log.warn("Chat stream failed. roomId={}, userMessageId={}", roomId, userMessageId, error);
            finish("error", ChatStreamError.of(ErrorCode.AI_UNAVAILABLE));
        }

        @Override
        protected void hookOnComplete() {
            if (!state.compareAndSet(State.STREAMING, State.SAVING)) {
                return;
            }

            String text = answer.toString();
            if (text.isBlank()) {
                log.warn("Chat stream ended without answer. roomId={}, userMessageId={}", roomId, userMessageId);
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
                finish("error", ChatStreamError.of(ErrorCode.INTERNAL_ERROR));
                return;
            }

            finish("done", done);
        }

        /** 연결이 끊겼거나 타임아웃이 난 스트림을 버린다. STREAMING 일 때만 구독을 취소하고 부분 답변은 저장하지 않는다. */
        private void abandon() {
            if (state.compareAndSet(State.STREAMING, State.TERMINATED)) {
                dispose();
            }
        }

        /** emitter 최대 시간이 지났다. 이벤트는 보내지 않고 연결만 닫는다(오류 이벤트는 유휴 타임아웃의 몫이다). */
        private void onEmitterTimeout() {
            abandon();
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
