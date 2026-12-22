package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClient.ChatClientRequestSpec;
import org.springframework.ai.chat.client.ChatClient.StreamResponseSpec;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;
import org.springframework.ai.tool.definition.ToolDefinition;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.RETURNS_SELF;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class McpChatServiceTest {

    private final ChatClient chatClient = mock(ChatClient.class);
    private final ChatClientRequestSpec request = mock(ChatClientRequestSpec.class, RETURNS_SELF);
    private final StreamResponseSpec stream = mock(StreamResponseSpec.class);
    private final ToolCallbackProvider mcpTools = mock(ToolCallbackProvider.class);
    private final McpChatService assistant = new McpChatService(chatClient, mcpTools);

    private ToolCallback toolNamed(String name) {
        ToolCallback callback = mock(ToolCallback.class);
        ToolDefinition definition = mock(ToolDefinition.class);
        when(definition.name()).thenReturn(name);
        when(callback.getToolDefinition()).thenReturn(definition);
        return callback;
    }

    @Test
    @DisplayName("도구를 출처 수집 콜백으로 감싸 요청마다 넘기고, roomId/memberId 를 toolContext 로 넘긴다")
    void passesWrappedToolsAndContext() {
        ToolCallback cases = toolNamed("search_cases");
        ToolCallback rulings = toolNamed("search_rulings");
        when(mcpTools.getToolCallbacks()).thenReturn(new ToolCallback[] {cases, rulings});
        when(chatClient.prompt()).thenReturn(request);
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenReturn(Flux.just("안녕", "하세요"));
        List<Object> passedTools = new ArrayList<>();
        when(request.tools(any(Object[].class))).thenAnswer(invocation -> {
            passedTools.addAll(List.of(invocation.getArguments()));
            return request;
        });

        AssistantStream result = assistant.stream(101L, 7L, "연차 수당은 어떻게 받나요?");

        assertThat(result.content().collectList().block()).containsExactly("안녕", "하세요");
        assertThat(result.sources().snapshot()).isEmpty();
        assertThat(passedTools).hasSize(2)
                .allSatisfy(tool -> assertThat(tool).isInstanceOf(CollectingToolCallback.class));
        assertThat(passedTools).extracting(tool -> ((ToolCallback) tool).getToolDefinition().name())
                .containsExactly("search_cases", "search_rulings");
        verify(request).user("연차 수당은 어떻게 받나요?");
        verify(request).toolContext(Map.of("roomId", 101L, "memberId", 7L));
    }

    @Test
    @DisplayName("질문마다 출처 수집기가 새로 만들어져 서로 섞이지 않는다")
    void collectorPerCall() {
        when(mcpTools.getToolCallbacks()).thenReturn(new ToolCallback[0]);
        when(chatClient.prompt()).thenReturn(request);
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenReturn(Flux.empty());

        AssistantStream first = assistant.stream(1L, 1L, "질문 하나");
        AssistantStream second = assistant.stream(1L, 1L, "질문 둘");

        assertThat(first.sources()).isNotSameAs(second.sources());
    }

    @Test
    @DisplayName("도구 목록은 stream() 을 부를 때가 아니라 구독할 때 읽는다(구독 전에는 MCP 클라이언트도 모델도 건드리지 않는다)")
    void toolsAreListedOnSubscribe() {
        when(mcpTools.getToolCallbacks()).thenReturn(new ToolCallback[0]);
        when(chatClient.prompt()).thenReturn(request);
        when(request.stream()).thenReturn(stream);
        when(stream.content()).thenReturn(Flux.just("응답"));

        AssistantStream result = assistant.stream(1L, 2L, "질문");

        verifyNoInteractions(mcpTools, chatClient);

        assertThat(result.content().collectList().block()).containsExactly("응답");
        verify(mcpTools, times(1)).getToolCallbacks();
        verify(chatClient, times(1)).prompt();
    }

    @Test
    @DisplayName("MCP 연결 실패로 도구 목록을 읽지 못하면 stream() 이 던지지 않고 content 의 McpToolUnavailableException 오류 신호로 도착한다")
    void toolListingFailureArrivesAsFluxError() {
        IllegalStateException failure = new IllegalStateException("Client failed to initialize");
        when(mcpTools.getToolCallbacks()).thenThrow(failure);

        AssistantStream result = assistant.stream(1L, 2L, "질문");

        assertThatThrownBy(() -> result.content().collectList().block())
                .isInstanceOf(McpToolUnavailableException.class)
                .hasCause(failure);
        verifyNoInteractions(chatClient);
        assertThat(result.sources().snapshot()).isEmpty();
    }

    @Test
    @DisplayName("roomId/memberId 가 양수가 아니거나 질문이 비어 있으면 구독 없이 즉시(동기로) 거절하고 도구 목록도 읽지 않는다")
    void rejectsInvalidArguments() {
        assertThatThrownBy(() -> assistant.stream(0L, 1L, "질문")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assistant.stream(1L, -1L, "질문")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assistant.stream(1L, 1L, " ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> assistant.stream(1L, 1L, null)).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(chatClient, mcpTools);
    }
}
