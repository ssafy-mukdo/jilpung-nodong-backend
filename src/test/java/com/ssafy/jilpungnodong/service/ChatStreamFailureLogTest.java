package com.ssafy.jilpungnodong.service;

import java.util.List;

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
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 모델 스트림이 실패해도 라이브러리가 같은 예외를 여러 번 ERROR 로 남기지 않는지 확인한다.
 * 실패 로그는 ChatStreamService 가 요청 정보와 함께 한 번 남기므로, 여기서는 라이브러리 쪽 ERROR 가 없는지만 본다.
 * 로깅 설정(logback-spring.xml)을 실제로 적용하려고 빈이 없는 최소 컨텍스트로 부트 로깅을 거친다.
 */
@SpringBootTest(
        classes = ChatStreamFailureLogTest.EmptyConfig.class,
        webEnvironment = SpringBootTest.WebEnvironment.NONE
)
class ChatStreamFailureLogTest {

    private static final String AGGREGATOR = "org.springframework.ai.chat.model.MessageAggregator";

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private ListAppender<ILoggingEvent> logs;

    @Configuration
    static class EmptyConfig {
    }

    @BeforeEach
    void attach() {
        logs = new ListAppender<>();
        logs.start();
        root.addAppender(logs);
    }

    @AfterEach
    void detach() {
        root.detachAppender(logs);
    }

    @Test
    @DisplayName("모델 스트림이 실패하면 예외는 그대로 전달되고, 같은 예외를 Aggregation Error 로 거듭 남기지 않는다")
    void modelStreamFailureDoesNotLogAggregationErrors() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        when(chatModel.stream(any(Prompt.class))).thenReturn(Flux.error(new IllegalStateException("llm down")));
        McpChatService assistant = new McpChatService(ChatClient.create(chatModel), () -> new ToolCallback[0]);

        assertThatThrownBy(() -> assistant.stream(101L, 7L, "연차 수당은 어떻게 받나요?").content().collectList().block())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("llm down");

        assertThat(eventsAtOrAbove(Level.ERROR)).isEmpty();
        assertThat(logs.list).extracting(ILoggingEvent::getLoggerName).doesNotContain(AGGREGATOR);
    }

    private List<ILoggingEvent> eventsAtOrAbove(Level level) {
        return logs.list.stream().filter(event -> event.getLevel().isGreaterOrEqual(level)).toList();
    }
}
