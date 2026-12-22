package com.ssafy.jilpungnodong.service;

import java.util.Map;

import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CollectingToolCallbackTest {

    private static final String RESULT = "{\"items\":[{\"type\":\"FAQ\",\"id\":1,\"sourceName\":\"faq\","
            + "\"sourceKey\":\"faq-1\",\"title\":\"제목\",\"question\":\"질문\",\"answer\":\"답변\","
            + "\"docNo\":null,\"answeredAt\":null,\"similarity\":0.9}]}";

    private final ToolCallback delegate = mock(ToolCallback.class);
    private final SourceCollector collector = new SourceCollector();
    private final CollectingToolCallback callback = new CollectingToolCallback(delegate, collector);

    @Test
    @DisplayName("정의와 메타데이터는 위임 대상의 것을 그대로 쓴다")
    void delegatesDefinition() {
        ToolDefinition definition = mock(ToolDefinition.class);
        ToolMetadata metadata = mock(ToolMetadata.class);
        when(delegate.getToolDefinition()).thenReturn(definition);
        when(delegate.getToolMetadata()).thenReturn(metadata);

        assertThat(callback.getToolDefinition()).isSameAs(definition);
        assertThat(callback.getToolMetadata()).isSameAs(metadata);
    }

    @Test
    @DisplayName("toolContext 와 함께 부르면 위임하고, 결과는 그대로 돌려주며 출처를 수집한다")
    void collectsFromContextCall() {
        ToolContext context = new ToolContext(Map.of("roomId", 1L, "memberId", 2L));
        when(delegate.call("{\"query\":\"q\"}", context)).thenReturn(RESULT);

        String result = callback.call("{\"query\":\"q\"}", context);

        assertThat(result).isEqualTo(RESULT);
        assertThat(collector.snapshot()).hasSize(1);
        verify(delegate).call("{\"query\":\"q\"}", context);
    }

    @Test
    @DisplayName("toolContext 없이 불러도 위임하고 출처를 수집한다")
    void collectsFromPlainCall() {
        when(delegate.call("{}")).thenReturn(RESULT);

        assertThat(callback.call("{}")).isEqualTo(RESULT);
        assertThat(collector.snapshot()).hasSize(1);
    }

    @Test
    @DisplayName("결과를 해석할 수 없어도 호출 결과는 그대로 돌려준다")
    void toleratesUnparseableResult() {
        when(delegate.call("{}")).thenReturn("그냥 문장");

        assertThat(callback.call("{}")).isEqualTo("그냥 문장");
        assertThat(collector.snapshot()).isEmpty();
    }

    @Test
    @DisplayName("서버 도구가 돌려준 ToolExecutionException 은 McpToolUnavailableException 으로 던지고 원인을 보존하며 출처는 비어 있다")
    void convertsToolExecutionException() {
        ToolContext context = new ToolContext(Map.of());
        ToolDefinition definition = mock(ToolDefinition.class);
        when(definition.name()).thenReturn("search_cases");
        when(delegate.getToolDefinition()).thenReturn(definition);
        ToolExecutionException original = new ToolExecutionException(
                definition,
                new IllegalStateException("이 채팅방에 접근할 수 없어 검색하지 않았습니다.")
        );
        when(delegate.call("{}", context)).thenThrow(original);
        when(delegate.call("{}")).thenThrow(original);

        assertThatThrownBy(() -> callback.call("{}", context))
                .isInstanceOf(McpToolUnavailableException.class)
                .hasCause(original)
                .hasMessageContaining("search_cases");
        assertThatThrownBy(() -> callback.call("{}"))
                .isInstanceOf(McpToolUnavailableException.class)
                .hasCause(original);
        assertThat(collector.snapshot()).isEmpty();
    }

    @Test
    @DisplayName("ToolExecutionException 이 아닌 런타임 예외(McpError, 전송 오류 등)도 McpToolUnavailableException 으로 던지고 원인을 보존한다")
    void convertsOtherRuntimeFailures() {
        ToolContext context = new ToolContext(Map.of());
        ToolDefinition definition = mock(ToolDefinition.class);
        when(definition.name()).thenReturn("search_cases");
        when(delegate.getToolDefinition()).thenReturn(definition);
        RuntimeException failure = new IllegalStateException("connect to http://10.0.0.5:8080/mcp failed");
        when(delegate.call("{}", context)).thenThrow(failure);
        when(delegate.call("{}")).thenThrow(failure);

        assertThatThrownBy(() -> callback.call("{}", context))
                .isInstanceOf(McpToolUnavailableException.class)
                .hasCause(failure)
                .hasMessageNotContaining("10.0.0.5");
        assertThatThrownBy(() -> callback.call("{}"))
                .isInstanceOf(McpToolUnavailableException.class)
                .hasCause(failure);
        assertThat(collector.snapshot()).isEmpty();
    }
}
