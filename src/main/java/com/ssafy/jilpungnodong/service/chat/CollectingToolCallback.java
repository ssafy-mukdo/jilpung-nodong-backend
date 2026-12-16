package com.ssafy.jilpungnodong.service.chat;

import java.util.function.Supplier;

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
 * 위임 호출이 던진 ToolExecutionException(서버 도구가 돌려준 오류)은 그대로 전달한다. 그 밖의 런타임 예외(McpError,
 * 전송 오류 등)는 일반 안내 문구의 ToolExecutionException 으로 감싼다. 감싸지 않으면 예외가 그대로 스트림을 끊고,
 * 원문에는 내부 주소나 스택 정보가 있을 수 있어 모델에게 넘기기에도 맞지 않는다. 원인은 서버 로그에만 남긴다.
 */
@Slf4j
final class CollectingToolCallback implements ToolCallback {

    // 모델이 읽는 문구다. 내부 사정은 담지 않는다.
    static final String FAILURE_MESSAGE = "검색 도구를 호출하는 중 오류가 발생해 검색하지 못했습니다.";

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
            throw e;
        } catch (RuntimeException e) {
            ToolDefinition definition = delegate.getToolDefinition();
            log.error("MCP 도구 호출이 실패했습니다. tool={}", definition.name(), e);
            // ToolExecutionException 의 메시지는 cause 의 메시지다. 원인이 RuntimeException 이어야 처리기가 메시지를 모델에게 넘긴다.
            throw new ToolExecutionException(definition, new IllegalStateException(FAILURE_MESSAGE, e));
        }
    }

    private String collect(String result) {
        collector.addAll(SourceItemExtractor.extract(result));
        return result;
    }
}
