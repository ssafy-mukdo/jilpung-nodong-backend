package com.ssafy.jilpungnodong.service;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.beans.factory.NoSuchBeanDefinitionException;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LlmChatRoomTitleGeneratorTest {

    private static final String QUESTION = "연차를 못 쓰고 퇴사하면 연차 수당을 받을 수 있나요?";
    private static final String FALLBACK = ChatRoomTitles.fallback(QUESTION);
    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final Logger logger = (Logger) LoggerFactory.getLogger(LlmChatRoomTitleGenerator.class);
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void attach() {
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(logs);
    }

    @Test
    @DisplayName("모델 응답을 다듬어 제목으로 쓴다")
    void usesCleanedModelTitle() {
        LlmChatRoomTitleGenerator generator = generator((system, user) -> "  \"퇴사 시 연차 수당 청구\"\n설명입니다  ");

        assertThat(generator.generate(QUESTION)).isEqualTo("퇴사 시 연차 수당 청구");
        assertThat(warnings()).isEmpty();
    }

    @Test
    @DisplayName("지시는 시스템 메시지에, 질문은 태그로 감싼 사용자 메시지에 따로 담는다")
    void separatesInstructionAndQuestion() {
        AtomicReference<String> systemSeen = new AtomicReference<>();
        AtomicReference<String> userSeen = new AtomicReference<>();
        LlmChatRoomTitleGenerator generator = generator((system, user) -> {
            systemSeen.set(system);
            userSeen.set(user);
            return "연차 수당 문의";
        });

        generator.generate(QUESTION);

        assertThat(systemSeen.get()).isEqualTo(LlmChatRoomTitleGenerator.SYSTEM_PROMPT).doesNotContain(QUESTION);
        assertThat(userSeen.get()).isEqualTo("<question>\n" + QUESTION + "\n</question>");
    }

    @Test
    @DisplayName("모델에는 질문 앞부분 500자만 보낸다")
    void sendsOnlyQuestionHead() {
        AtomicReference<String> userSeen = new AtomicReference<>();
        LlmChatRoomTitleGenerator generator = generator((system, user) -> {
            userSeen.set(user);
            return "제목";
        });

        generator.generate("가".repeat(LlmChatRoomTitleGenerator.MAX_QUESTION_CODE_POINTS + 300));

        assertThat(userSeen.get()).isEqualTo("<question>\n"
                + "가".repeat(LlmChatRoomTitleGenerator.MAX_QUESTION_CODE_POINTS) + "\n</question>");
    }

    @Test
    @DisplayName("모델 호출이 예외를 던지면 대체 제목을 쓰고 WARN 한 줄만 남긴다(스택과 질문 원문 없이)")
    void fallsBackWhenModelThrows() {
        LlmChatRoomTitleGenerator generator = generator((system, user) -> {
            throw new IllegalStateException("model down");
        });

        assertThat(generator.generate(QUESTION)).isEqualTo(FALLBACK);

        List<ILoggingEvent> warnings = warnings();
        assertThat(warnings).hasSize(1);
        ILoggingEvent warning = warnings.get(0);
        assertThat(warning.getFormattedMessage()).contains("IllegalStateException").contains("model down");
        assertThat(warning.getFormattedMessage()).doesNotContain(QUESTION).doesNotContain("연차");
        assertThat(warning.getThrowableProxy()).isNull();
    }

    @Test
    @DisplayName("시간 안에 응답하지 않으면 대체 제목을 쓰고 기다리지 않는다")
    void fallsBackWhenModelTimesOut() throws InterruptedException {
        CountDownLatch release = new CountDownLatch(1);
        LlmChatRoomTitleGenerator generator = new LlmChatRoomTitleGenerator((system, user) -> {
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return "너무 늦은 제목";
        }, Duration.ofMillis(100));

        try {
            long startedNanos = System.nanoTime();
            String title = generator.generate(QUESTION);
            Duration elapsed = Duration.ofNanos(System.nanoTime() - startedNanos);

            assertThat(title).isEqualTo(FALLBACK);
            assertThat(elapsed).isLessThan(Duration.ofSeconds(10));
            assertThat(warnings()).hasSize(1);
            assertThat(warnings().get(0).getThrowableProxy()).isNull();
        } finally {
            release.countDown();
        }
    }

    @Test
    @DisplayName("응답이 비었거나 다듬고 나면 남는 것이 없으면 대체 제목을 쓴다")
    void fallsBackWhenResponseIsEmpty() {
        for (String empty : new String[] {null, "", "   ", "\n\n", "\"\""}) {
            logs.list.clear();
            LlmChatRoomTitleGenerator generator = generator((system, user) -> empty);

            assertThat(generator.generate(QUESTION)).as("응답: %s", empty).isEqualTo(FALLBACK);
            assertThat(warnings()).hasSize(1);
        }
    }

    @Test
    @DisplayName("모델 응답이 100자를 넘으면 100자로 자른다")
    void cutsLongModelTitle() {
        LlmChatRoomTitleGenerator generator = generator((system, user) -> "가".repeat(150));

        assertThat(generator.generate(QUESTION)).isEqualTo("가".repeat(ChatRoomService.MAX_TITLE_LENGTH));
    }

    @Test
    @DisplayName("모델을 쓸 수 없는 환경이면 호출 없이 대체 제목을 쓴다")
    void usesFallbackWhenModelUnavailable() {
        LlmChatRoomTitleGenerator generator = new LlmChatRoomTitleGenerator((LlmChatRoomTitleGenerator.TitleModelCall) null, TIMEOUT);

        assertThat(generator.generate(QUESTION)).isEqualTo(FALLBACK);
    }

    @Test
    @DisplayName("ChatClient 빌더가 없거나 만들다 실패해도 앱은 뜨고 대체 제목을 쓴다")
    @SuppressWarnings("unchecked")
    void usesFallbackWhenBuilderMissing() {
        ObjectProvider<ChatClient.Builder> missing = mock(ObjectProvider.class);
        when(missing.getIfAvailable()).thenReturn(null);
        ObjectProvider<ChatClient.Builder> failing = mock(ObjectProvider.class);
        when(failing.getIfAvailable()).thenThrow(new NoSuchBeanDefinitionException(ChatModel.class));

        assertThat(new LlmChatRoomTitleGenerator(missing, TIMEOUT).generate(QUESTION)).isEqualTo(FALLBACK);
        assertThat(new LlmChatRoomTitleGenerator(failing, TIMEOUT).generate(QUESTION)).isEqualTo(FALLBACK);
    }

    @Test
    @DisplayName("전용 ChatClient 는 시스템과 사용자 메시지 두 개만 보내고, 질문 속 중괄호도 그대로 둔다")
    @SuppressWarnings("unchecked")
    void sendsOnlySystemAndUserMessages() {
        String question = "{year} 연차 수당은 {0} 어떻게 계산하나요?";
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        AtomicReference<Prompt> sent = new AtomicReference<>();
        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            sent.set(invocation.getArgument(0));
            return new ChatResponse(List.of(new Generation(new AssistantMessage("연차 수당 계산 방법"))));
        });
        ObjectProvider<ChatClient.Builder> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(ChatClient.builder(chatModel));

        String title = new LlmChatRoomTitleGenerator(provider, TIMEOUT).generate(question);

        assertThat(title).isEqualTo("연차 수당 계산 방법");
        List<Message> messages = sent.get().getInstructions();
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0)).isInstanceOf(SystemMessage.class);
        assertThat(messages.get(0).getText()).isEqualTo(LlmChatRoomTitleGenerator.SYSTEM_PROMPT);
        assertThat(messages.get(1)).isInstanceOf(UserMessage.class);
        assertThat(messages.get(1).getText()).isEqualTo("<question>\n" + question + "\n</question>");
        assertThat(sent.get().getOptions()).isInstanceOf(ToolCallingChatOptions.class);
        // 도구는 하나도 붙이지 않는다(옵션에 도구 콜백이 없거나 비어 있다).
        var toolCallbacks = ((ToolCallingChatOptions) sent.get().getOptions()).getToolCallbacks();
        assertThat(toolCallbacks == null || toolCallbacks.isEmpty()).isTrue();
        verify(chatModel).call(any(Prompt.class));
    }

    private LlmChatRoomTitleGenerator generator(LlmChatRoomTitleGenerator.TitleModelCall call) {
        return new LlmChatRoomTitleGenerator(call, TIMEOUT);
    }

    private List<ILoggingEvent> warnings() {
        return logs.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN)).toList();
    }
}
