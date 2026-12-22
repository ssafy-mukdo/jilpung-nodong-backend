package com.ssafy.jilpungnodong.service;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.chat.ChatMessageResponse;
import com.ssafy.jilpungnodong.dto.chat.CreateChatMessageRequest;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecision;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecisionStatus;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.FaqSearchResult;
import com.ssafy.jilpungnodong.entity.ChatRoom;
import com.ssafy.jilpungnodong.entity.MessageRole;
import com.ssafy.jilpungnodong.mapper.ChatMessageMapper;
import com.ssafy.jilpungnodong.mapper.ChatRoomMapper;
import com.ssafy.jilpungnodong.support.SearchMatchFixtures;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 제목 자동 생성이 ChatStreamService.open() 에서 한 번, 백그라운드로만 시작되는지 확인한다.
 * ChatStreamService 를 직접 만들어 목과 연결한다(SSE 이벤트 계약은 ChatStreamApiTest 가 따로 본다).
 * 비동기 검증은 고정 sleep 없이 Mockito timeout 이나 완료 신호(CompletableFuture, CountDownLatch)로 기다린다.
 */
class ChatStreamServiceRoomTitleTest {

    private static final long MEMBER_ID = 7L;
    private static final long ROOM_ID = 1L;
    private static final long USER_MESSAGE_ID = 10L;
    private static final long ASSISTANT_MESSAGE_ID = 11L;
    private static final String QUESTION = "연차 수당은 어떻게 계산하나요?";
    private static final String DEFAULT_TITLE = ChatRoomService.DEFAULT_TITLE;
    private static final long WAIT_MILLIS = 3000;

    private final JsonMapper json = JsonMapper.builder().build();
    private final ChatMessageService chatMessages = mock(ChatMessageService.class);
    private final ChatMetricsService metrics = mock(ChatMetricsService.class);
    private final McpChatService mcpChat = mock(McpChatService.class);
    private final FaqService faqService = mock(FaqService.class);
    private final FaqAnswerDecisionService faqDecision = mock(FaqAnswerDecisionService.class);
    private final ChatRoomMapper chatRooms = mock(ChatRoomMapper.class);
    private final ChatMessageMapper chatMessageMapper = mock(ChatMessageMapper.class);

    @BeforeEach
    @SuppressWarnings("unchecked")
    void stubCommon() {
        when(chatMessages.createUserMessage(anyLong(), anyLong(), any())).thenReturn(message(MessageRole.USER, QUESTION));
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenReturn(message(MessageRole.ASSISTANT, "답변"));
        when(mcpChat.stream(ROOM_ID, MEMBER_ID, QUESTION))
                .thenReturn(new AssistantStream(Flux.just("답변"), new SourceCollector()));
        when(chatRooms.findByIdAndMemberId(ROOM_ID, MEMBER_ID)).thenReturn(ChatRoom.create(MEMBER_ID, DEFAULT_TITLE));
        when(chatRooms.updateTitleIfDefault(anyLong(), anyLong(), anyString(), anyString())).thenReturn(1);
    }

    @Test
    @DisplayName("LLM 경로의 질문을 저장하면 제목 생성을 백그라운드로 요청한다")
    void requestsTitleOnLlmPath() {
        ChatRoomTitleService titleService = mock(ChatRoomTitleService.class);

        SseEmitter emitter = service(titleService, ChatStreamService.AnswerMode.BASELINE).open(MEMBER_ID, ROOM_ID, request());

        assertThat(emitter).isNotNull();
        verify(titleService, timeout(WAIT_MILLIS)).assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION);
    }

    @Test
    @DisplayName("FAQ 고정 답변 경로에서도 제목 생성을 요청한다")
    void requestsTitleOnFaqPath() {
        ChatRoomTitleService titleService = mock(ChatRoomTitleService.class);
        FaqMatch faq = SearchMatchFixtures.faq(5L, "연차 사용", "FAQ 답변", 0.93);
        when(faqService.search(QUESTION)).thenReturn(new FaqSearchResult(List.of(faq), 14L));
        when(faqDecision.evaluate(QUESTION, List.of(faq), null)).thenReturn(
                new FaqAnswerDecision(FaqAnswerDecisionStatus.ACCEPTED, faq, null, null, 0, 242L, 0.93, 2));

        SseEmitter emitter = service(titleService, ChatStreamService.AnswerMode.OPTIMIZED).open(MEMBER_ID, ROOM_ID, request());

        assertThat(emitter).isNotNull();
        verifyNoInteractions(mcpChat);
        verify(titleService, timeout(WAIT_MILLIS)).assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION);
    }

    @Test
    @DisplayName("질문 저장에 실패하면(예외) 제목 생성을 요청하지 않는다")
    void doesNotRequestTitleWhenQuestionNotSaved() {
        ChatRoomTitleService titleService = mock(ChatRoomTitleService.class);
        when(chatMessages.createUserMessage(anyLong(), anyLong(), any())).thenThrow(new IllegalStateException("db down"));

        org.assertj.core.api.Assertions.assertThatThrownBy(
                        () -> service(titleService, ChatStreamService.AnswerMode.BASELINE).open(MEMBER_ID, ROOM_ID, request()))
                .isInstanceOf(IllegalStateException.class);

        verifyNoInteractions(titleService);
    }

    @Test
    @DisplayName("첫 질문이면 만든 제목을 기본 제목일 때만 바뀌는 UPDATE 로 저장한다")
    void firstQuestionSavesTitle() throws Exception {
        when(chatMessageMapper.countUserMessagesBefore(ROOM_ID, USER_MESSAGE_ID)).thenReturn(0L);
        CompletableFuture<Boolean> finished = new CompletableFuture<>();
        ChatRoomTitleService titleService = observed(question -> "연차 수당 계산 방법", finished);

        service(titleService, ChatStreamService.AnswerMode.BASELINE).open(MEMBER_ID, ROOM_ID, request());

        assertThat(finished.get(WAIT_MILLIS, TimeUnit.MILLISECONDS)).isTrue();
        verify(chatRooms).updateTitleIfDefault(ROOM_ID, MEMBER_ID, "연차 수당 계산 방법", DEFAULT_TITLE);
    }

    @Test
    @DisplayName("두 번째 이후 질문이면 모델도 부르지 않고 제목도 저장하지 않는다")
    void secondQuestionDoesNotSaveTitle() throws Exception {
        when(chatMessageMapper.countUserMessagesBefore(ROOM_ID, USER_MESSAGE_ID)).thenReturn(1L);
        CompletableFuture<Boolean> finished = new CompletableFuture<>();
        ChatRoomTitleGenerator generator = mock(ChatRoomTitleGenerator.class);
        ChatRoomTitleService titleService = observed(generator, finished);

        service(titleService, ChatStreamService.AnswerMode.BASELINE).open(MEMBER_ID, ROOM_ID, request());

        assertThat(finished.get(WAIT_MILLIS, TimeUnit.MILLISECONDS)).isFalse();
        verifyNoInteractions(generator);
        verify(chatRooms, never()).updateTitleIfDefault(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("제목 생성기가 예외를 던져도 open() 은 정상으로 돌아오고 제목은 저장되지 않는다")
    void openSucceedsWhenGeneratorThrows() throws Exception {
        when(chatMessageMapper.countUserMessagesBefore(ROOM_ID, USER_MESSAGE_ID)).thenReturn(0L);
        CompletableFuture<Boolean> finished = new CompletableFuture<>();
        ChatRoomTitleService titleService = observed(question -> {
            throw new IllegalStateException("model down");
        }, finished);

        SseEmitter emitter = service(titleService, ChatStreamService.AnswerMode.BASELINE).open(MEMBER_ID, ROOM_ID, request());

        assertThat(emitter).isNotNull();
        assertThat(finished.get(WAIT_MILLIS, TimeUnit.MILLISECONDS)).isFalse();
        verify(chatRooms, never()).updateTitleIfDefault(anyLong(), anyLong(), anyString(), anyString());
        verify(mcpChat).stream(ROOM_ID, MEMBER_ID, QUESTION);
    }

    @Test
    @DisplayName("제목 생성이 오래 걸려도 open() 은 기다리지 않고 답변 스트림을 연다")
    void openDoesNotWaitForTitleGeneration() throws Exception {
        when(chatMessageMapper.countUserMessagesBefore(ROOM_ID, USER_MESSAGE_ID)).thenReturn(0L);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Boolean> finished = new CompletableFuture<>();
        ChatRoomTitleService titleService = observed(question -> {
            entered.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "늦게 만든 제목";
        }, finished);

        try {
            SseEmitter emitter = service(titleService, ChatStreamService.AnswerMode.BASELINE).open(MEMBER_ID, ROOM_ID, request());

            assertThat(emitter).isNotNull();
            assertThat(entered.await(WAIT_MILLIS, TimeUnit.MILLISECONDS)).isTrue();
            assertThat(finished).isNotDone();
            verify(mcpChat).stream(ROOM_ID, MEMBER_ID, QUESTION);
        } finally {
            release.countDown();
        }
        assertThat(finished.get(WAIT_MILLIS, TimeUnit.MILLISECONDS)).isTrue();
    }

    private ChatRoomTitleService observed(ChatRoomTitleGenerator generator, CompletableFuture<Boolean> finished) {
        ChatRoomTitleService titleService = spy(new ChatRoomTitleService(chatRooms, chatMessageMapper, generator));
        doAnswer(invocation -> {
            Object result = invocation.callRealMethod();
            finished.complete((Boolean) result);
            return result;
        }).when(titleService).assignIfFirstQuestion(any(), any(), any(), any());

        return titleService;
    }

    @SuppressWarnings("unchecked")
    private ChatStreamService service(ChatRoomTitleService titleService, ChatStreamService.AnswerMode answerMode) {
        ObjectProvider<McpChatService> mcpProvider = mock(ObjectProvider.class);
        when(mcpProvider.getIfAvailable()).thenReturn(mcpChat);

        return new ChatStreamService(
                chatMessages,
                metrics,
                titleService,
                mcpProvider,
                faqService,
                faqDecision,
                json,
                answerMode,
                java.time.Duration.ofSeconds(60),
                java.time.Duration.ofMinutes(10)
        );
    }

    private CreateChatMessageRequest request() {
        return new CreateChatMessageRequest(QUESTION);
    }

    private ChatMessageResponse message(MessageRole role, String content) {
        boolean user = role == MessageRole.USER;

        return new ChatMessageResponse(
                user ? USER_MESSAGE_ID : ASSISTANT_MESSAGE_ID,
                ROOM_ID,
                user ? null : USER_MESSAGE_ID,
                role,
                content,
                json.createArrayNode(),
                Instant.now()
        );
    }
}
