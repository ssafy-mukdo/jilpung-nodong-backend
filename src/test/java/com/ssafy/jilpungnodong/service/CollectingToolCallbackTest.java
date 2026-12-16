package com.ssafy.jilpungnodong.service;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.DefaultToolExecutionExceptionProcessor;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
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
    @DisplayName("위임 호출이 던진 예외는 삼키지 않고 전달하며 출처는 비어 있다")
    void propagatesExceptions() {
        ToolContext context = new ToolContext(Map.of());
        when(delegate.call("{}", context)).thenThrow(new ToolExecutionException(
                mock(ToolDefinition.class),
                new IllegalStateException("실패")
        ));

        assertThatThrownBy(() -> callback.call("{}", context)).isInstanceOf(ToolExecutionException.class);
        assertThat(collector.snapshot()).isEmpty();
    }

    @Test
    @DisplayName("서버 도구가 돌려준 ToolExecutionException 은 감싸지 않고 같은 예외 그대로 전달하며 출처는 비어 있다")
    void propagatesToolExecutionExceptionAsIs() {
        ToolContext context = new ToolContext(Map.of());
        ToolExecutionException original = new ToolExecutionException(
                mock(ToolDefinition.class),
                new IllegalStateException("이 채팅방에 접근할 수 없어 검색하지 않았습니다.")
        );
        when(delegate.call("{}", context)).thenThrow(original);

        assertThatThrownBy(() -> callback.call("{}", context)).isSameAs(original);
        assertThat(collector.snapshot()).isEmpty();
    }

    @Test
    @DisplayName("ToolExecutionException 이 아닌 런타임 예외(McpError, 전송 오류 등)는 일반 안내 문구의 ToolExecutionException 으로 감싼다")
    void wrapsOtherRuntimeFailures() {
        ToolContext context = new ToolContext(Map.of());
        ToolDefinition definition = mock(ToolDefinition.class);
        when(definition.name()).thenReturn("search_cases");
        when(delegate.getToolDefinition()).thenReturn(definition);
        RuntimeException leak = new IllegalStateException("connect to http://10.0.0.5:8080/mcp failed");
        when(delegate.call("{}", context)).thenThrow(leak);
        when(delegate.call("{}")).thenThrow(leak);

        assertThatThrownBy(() -> callback.call("{}", context))
                .isInstanceOfSatisfying(ToolExecutionException.class, e -> {
                    assertThat(e.getToolDefinition()).isSameAs(definition);
                    assertThat(e.getCause())
                            .isInstanceOf(RuntimeException.class)
                            .hasMessage(CollectingToolCallback.FAILURE_MESSAGE);
                    assertThat(e.getMessage()).isEqualTo(CollectingToolCallback.FAILURE_MESSAGE)
                            .doesNotContain("10.0.0.5");
                });
        assertThatThrownBy(() -> callback.call("{}")).isInstanceOf(ToolExecutionException.class)
                .hasMessage(CollectingToolCallback.FAILURE_MESSAGE);
        assertThat(collector.snapshot()).isEmpty();
    }

    @Test
    @DisplayName("감싼 예외는 기본 예외 처리기(throw-exception-on-error=false)를 거치면 스트림을 끊지 않고 안내 문구가 모델에게 돌아간다")
    void wrappedFailureBecomesToolResultInsteadOfBreakingTheStream() {
        ToolDefinition definition = mock(ToolDefinition.class);
        when(delegate.getToolDefinition()).thenReturn(definition);
        when(delegate.call("{}")).thenThrow(new IllegalArgumentException("내부 사정"));
        DefaultToolExecutionExceptionProcessor processor = new DefaultToolExecutionExceptionProcessor(false);

        Throwable thrown = catchThrowable(() -> callback.call("{}"));

        assertThat(thrown).isInstanceOf(ToolExecutionException.class);
        assertThat(processor.process((ToolExecutionException) thrown))
                .isEqualTo(CollectingToolCallback.FAILURE_MESSAGE);
    }
}
