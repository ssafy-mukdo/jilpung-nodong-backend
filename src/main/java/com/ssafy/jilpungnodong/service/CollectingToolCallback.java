package com.ssafy.jilpungnodong.service;

import java.util.function.Supplier;

import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.ai.tool.metadata.ToolMetadata;

/**
 * MCP 도구 콜백을 감싸 결과에서 출처를 수집한다. 호출은 그대로 위임하고, 결과 문자열을 읽어 collector 에 담을 뿐이다.
 * 루프백 구조에서는 도구 결과가 모델에게만 가므로, 화면에 보여 줄 출처는 이렇게 클라이언트 쪽에서 따로 잡아 둔다.
 * 해석에 실패해도 도구 호출 결과는 그대로 돌려준다.
 *
 * 위임 호출이 실패하면 오류 종류와 상관없이 McpToolUnavailableException 으로 던진다. 실패 문구를 도구 결과로 모델에게
 * 돌려주면 모델이 근거 없이 답변을 이어 가기 때문이다. 예외는 스트림을 끊고 호출한 쪽이 안내 오류로 마무리한다.
 */
@Slf4j
final class CollectingToolCallback implements ToolCallback {

    private final ToolCallback delegate;
    private final SourceCollector collector;

    CollectingToolCallback(ToolCallback delegate, SourceCollector collector) {
        this.delegate = delegate;
        this.collector = collector;
    }

    @Override
    public ToolDefinition getToolDefinition() {
        return delegate.getToolDefinition();
    }

    @Override
    public ToolMetadata getToolMetadata() {
        return delegate.getToolMetadata();
    }

    @Override
    public String call(String toolInput) {
        return collect(invoke(() -> delegate.call(toolInput)));
    }

    @Override
    public String call(String toolInput, ToolContext toolContext) {
        return collect(invoke(() -> delegate.call(toolInput, toolContext)));
    }

    private String invoke(Supplier<String> call) {
        try {
            return call.get();
        } catch (ToolExecutionException e) {
            // Spring AI 와 서버가 이미 오류를 남긴다.
            throw unavailable(e);
        } catch (RuntimeException e) {
            log.error("MCP 도구 호출이 실패했습니다. tool={}", toolName(), e);
            throw unavailable(e);
        }
    }

    private McpToolUnavailableException unavailable(RuntimeException cause) {
        return new McpToolUnavailableException("MCP 도구 호출이 실패했습니다. tool=" + toolName(), cause);
    }

    private String toolName() {
        return delegate.getToolDefinition().name();
    }

    private String collect(String result) {
        collector.addAll(SourceItemExtractor.extract(result));
        return result;
    }
}
