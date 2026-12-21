package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;

import java.util.Arrays;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.ToolCallbackProvider;

import reactor.core.publisher.Flux;

/**
 * 같은 프로세스의 MCP 도구(/mcp)를 루프백으로 부르는 노동법 상담 어시스턴트.
 *
 * 도구는 요청마다 넘긴다. defaultTools 로 미리 등록하거나 기동 시점에 도구 목록을 읽으면, 웹 서버 포트가 열리기 전에
 * 자기 자신에게 접속하려다 실패한다(MCP 클라이언트는 첫 사용 때 접속한다). roomId/memberId 는 toolContext 로 넘기며
 * MCP _meta 로 서버 도구에 전달된다. LLM 이 보는 도구 인자에는 들어가지 않는다.
 *
 * 메시지 저장, SSE 전송, 방 소유자 확인(채팅 API 단계)은 여기서 하지 않는다.
 */
public class McpChatService {

    private final ChatClient chatClient;
    private final ToolCallbackProvider mcpTools;

    public McpChatService(ChatClient chatClient, ToolCallbackProvider mcpTools) {
        this.chatClient = chatClient;
        this.mcpTools = mcpTools;
    }

    /**
     * 질문에 답한다. 답변은 content 로 흘러나오고, 도구가 찾은 출처는 sources 에, 모델 호출별 사용량은 usage 에 쌓인다.
     * 출처 수집기와 사용량 기록은 이 호출 전용이라 다른 질문과 섞이지 않는다.
     *
     * 인자 검사는 호출 즉시 던진다(IllegalArgumentException). 도구 목록은 구독할 때 읽는다. MCP 클라이언트가 첫 사용 때
     * 자기 자신에 접속하므로, 접속 실패는 이 메서드가 아니라 content 의 McpToolUnavailableException 오류 신호로 도착한다.
     * 도구 호출이 실패할 때도 같은 예외로 끝난다(CollectingToolCallback). 구독 한 번에 질문 하나를 처리하는 것을 전제로
     * 하며, 같은 AssistantStream 을 다시 구독하면 출처가 중복해서 쌓인다.
     */
    public AssistantStream stream(long roomId, long memberId, String question) {
        if (roomId <= 0 || memberId <= 0) {
            throw new IllegalArgumentException("roomId 와 memberId 는 양수여야 합니다.");
        }
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("질문이 비어 있습니다.");
        }

        SourceCollector collector = new SourceCollector();
        LlmUsageLedger ledger = new LlmUsageLedger();
        Flux<String> content = Flux.defer(() -> {
            ToolCallback[] tools = collectingTools(collector);
            return chatClient.prompt()
                    .user(question)
                    .tools((Object[]) tools)
                    .toolContext(Map.of("roomId", roomId, "memberId", memberId))
                    .advisors(new LlmUsageAdvisor(ledger))
                    .stream()
                    .content();
        });

        return new AssistantStream(content, collector, ledger);
    }

    private ToolCallback[] collectingTools(SourceCollector collector) {
        ToolCallback[] callbacks;
        try {
            callbacks = mcpTools.getToolCallbacks();
        } catch (RuntimeException e) {
            throw new McpToolUnavailableException("MCP 도구 목록을 가져오지 못했습니다.", e);
        }
        return Arrays.stream(callbacks)
                .map(callback -> (ToolCallback) new CollectingToolCallback(callback, collector))
                .toArray(ToolCallback[]::new);
    }
}
