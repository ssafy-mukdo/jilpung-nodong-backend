package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.metrics.LlmCallUsage;
import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * McpChatService 를 실제 ChatClient 위에 올려, 감싼 도구 콜백과 toolContext 가 모델 호출 옵션까지 닿는지 확인한다.
 * ChatModel 만 목으로 바꾸므로 LLM 호출은 없다. 도구 실행 루프는 도구가 실패했을 때 스트림이 끝나는 모양만 확인한다.
 */
class McpChatServiceRealClientTest {

    @Test
    @DisplayName("실제 ChatClient 가 감싼 콜백과 roomId/memberId toolContext 를 모델 호출 옵션으로 받는다")
    void realChatClientReceivesWrappedToolsAndContext() {
        ChatModel chatModel = mock(ChatModel.class);
        // Spring AI 2.0 의 ChatClient 는 모델의 기본 옵션(getOptions)을 복사해 요청 옵션을 만든다.
        when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        when(chatModel.stream(any(Prompt.class))).thenReturn(
                Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("안녕하세요")))))
        );

        ToolCallback searchCases = mock(ToolCallback.class);
        ToolDefinition definition = mock(ToolDefinition.class);
        when(definition.name()).thenReturn("search_cases");
        when(searchCases.getToolDefinition()).thenReturn(definition);
        ToolCallbackProvider mcpTools = () -> new ToolCallback[] {searchCases};

        McpChatService assistant = new McpChatService(ChatClient.create(chatModel), mcpTools);

        AssistantStream result = assistant.stream(101L, 7L, "연차 수당은 어떻게 받나요?");

        assertThat(result.content().collectList().block()).containsExactly("안녕하세요");
        ArgumentCaptor<Prompt> prompt = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).stream(prompt.capture());
        ToolCallingChatOptions options = (ToolCallingChatOptions) prompt.getValue().getOptions();
        assertThat(options.getToolCallbacks()).hasSize(1).first().isInstanceOf(CollectingToolCallback.class);
        assertThat(options.getToolCallbacks().get(0).getToolDefinition().name()).isEqualTo("search_cases");
        assertThat(options.getToolContext()).containsEntry("roomId", 101L).containsEntry("memberId", 7L);
        assertThat(prompt.getValue().getUserMessage().getText()).isEqualTo("연차 수당은 어떻게 받나요?");
    }

    @Test
    @DisplayName("실제 ChatClient 로 부르면 모델 호출 한 번의 모델 이름과 사용량이 반환된 기록부에 쌓인다")
    void realChatClientFillsUsageLedger() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        ChatResponseMetadata metadata = ChatResponseMetadata.builder()
                .model("gpt-test")
                .usage(new DefaultUsage(11, 3, 14))
                .build();
        when(chatModel.stream(any(Prompt.class))).thenReturn(
                Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("안녕하세요"))), metadata))
        );
        ToolCallbackProvider mcpTools = () -> new ToolCallback[0];

        McpChatService assistant = new McpChatService(ChatClient.create(chatModel), mcpTools);

        AssistantStream result = assistant.stream(101L, 7L, "연차 수당은 어떻게 받나요?");

        assertThat(result.usage().snapshot()).isEmpty();
        assertThat(result.content().collectList().block()).containsExactly("안녕하세요");
        assertThat(result.usage().snapshot()).containsExactly(new LlmCallUsage("gpt-test", 11, 3));
    }

    @Test
    @DisplayName("도구가 런타임 예외를 던지면 모델을 다시 부르지 않고 스트림이 McpToolUnavailableException 으로 끝난다")
    void toolRuntimeFailureEndsStreamWithoutCallingModelAgain() {
        IllegalStateException failure = new IllegalStateException("connection reset");

        assertToolFailureEndsStream(failure);
    }

    @Test
    @DisplayName("도구가 ToolExecutionException 을 던져도 도구 결과로 돌려주지 않고 스트림이 McpToolUnavailableException 으로 끝난다")
    void toolExecutionFailureEndsStreamWithoutCallingModelAgain() {
        ToolDefinition definition = mock(ToolDefinition.class);
        when(definition.name()).thenReturn("search_cases");
        ToolExecutionException failure = new ToolExecutionException(definition, new IllegalStateException("denied"));

        assertToolFailureEndsStream(failure);
    }

    private void assertToolFailureEndsStream(RuntimeException toolFailure) {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.getOptions()).thenReturn(ToolCallingChatOptions.builder().build());
        AssistantMessage toolCall = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "search_cases", "{}")))
                .build();
        when(chatModel.stream(any(Prompt.class))).thenReturn(
                Flux.just(new ChatResponse(List.of(new Generation(toolCall)))),
                Flux.just(new ChatResponse(List.of(new Generation(new AssistantMessage("근거 없는 답변")))))
        );

        ToolCallback searchCases = mock(ToolCallback.class);
        ToolDefinition definition = mock(ToolDefinition.class);
        when(definition.name()).thenReturn("search_cases");
        when(searchCases.getToolDefinition()).thenReturn(definition);
        when(searchCases.getToolMetadata()).thenReturn(ToolMetadata.builder().build());
        when(searchCases.call(any(String.class), any())).thenThrow(toolFailure);
        ToolCallbackProvider mcpTools = () -> new ToolCallback[] {searchCases};

        McpChatService assistant = new McpChatService(ChatClient.create(chatModel), mcpTools);

        AssistantStream result = assistant.stream(101L, 7L, "연차 수당은 어떻게 받나요?");

        assertThatThrownBy(() -> result.content().collectList().block())
                .isInstanceOf(McpToolUnavailableException.class)
                .hasCause(toolFailure);
        verify(chatModel, times(1)).stream(any(Prompt.class));
    }
}
