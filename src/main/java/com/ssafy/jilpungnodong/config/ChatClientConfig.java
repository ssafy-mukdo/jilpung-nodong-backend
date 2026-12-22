package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.service.McpChatService;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.mcp.McpToolFilter;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ChatClientConfig {

    /** application.yaml 의 spring.ai.mcp.client.streamable-http.connections 아래 자기 자신 접속 이름. */
    static final String SELF_CONNECTION = "self";

    static final String SYSTEM_PROMPT = """
            당신은 한국 노동법 상담을 돕는 AI 어시스턴트입니다.
            - 질문에 답하기 전에 먼저 search_cases 로 상담 문답을 검색하세요.
            - 법령의 해석이나 판단이 필요한 질문에는 search_rulings 로 고용노동부 질의회시도 검색하세요.
            - 답변은 검색된 자료를 근거로 하고, 어떤 자료를 바탕으로 했는지 제목이나 문서번호로 밝히세요.
            - 검색된 사례의 조건(사업장 규모, 근속 기간, 고용 형태)이 사용자의 상황과 다르면 그 사례를 근거로 인용하지 마세요. \
            사용자의 조건을 알 수 없어 사례 적용 여부가 갈리면 그 조건에 따라 달라진다고 밝히세요.
            - 검색 결과의 similarity 가 similarityThreshold 보다 낮은 자료는 약한 후보입니다. 질문과 실제로 같은 사안일 때만 사용하세요.
            - search_cases 결과가 없거나 모두 similarityThreshold 보다 낮으면 답하기 전에 search_rulings 도 검색하세요.
            - 두 도구를 모두 검색해도 질문에 맞는 자료가 없으면 찾지 못했다고 솔직하게 말하세요. 법 조문이나 판례를 지어내지 마세요.
            - 개별 사건의 최종 판단은 노무사나 고용노동부 상담 등 전문가 확인이 필요하다고 안내하세요.
            - 한국어로, 쉽고 간결하게 답하세요.""";

    /**
     * 모델에게는 자기 자신(self) 연결의 도구만 보인다. 나중에 다른 MCP 서버 연결이 설정에 추가되어도, 그 서버의 도구가
     * 모델에 노출되지 않고 toolContext(roomId, memberId)가 _meta 로 그 서버에 새어 나가지 않는다.
     * SDK 가 클라이언트 정보의 title 에 연결 이름을 넣는다. 자동 구성이 이 빈을 도구 제공자에 연결한다.
     */
    @Bean
    McpToolFilter mcpSelfOnlyToolFilter() {
        return (connection, tool) -> connection != null
                && connection.clientInfo() != null
                && SELF_CONNECTION.equals(connection.clientInfo().title());
    }

    /**
     * ChatClient 자체는 빈으로 노출하지 않는다. 다른 채팅 코드가 쓰는 ChatClient 와 주입 대상이 겹치지 않게 하기 위함이다.
     * ChatClient.Builder 는 프로토타입 빈이라 defaultSystem 설정이 다른 곳으로 새지 않는다.
     *
     * MCP 클라이언트를 끄면(spring.ai.mcp.client.enabled=false, 적재 실행 때 쓴다) SyncMcpToolCallbackProvider 빈이 없으므로
     * 이 빈도 만들지 않는다. 자동 구성과 같은 프로퍼티 조건이다.
     */
    @Bean
    @ConditionalOnProperty(
            prefix = "spring.ai.mcp.client",
            name = "enabled",
            havingValue = "true",
            matchIfMissing = true
    )
    McpChatService mcpChatService(ChatClient.Builder builder, SyncMcpToolCallbackProvider mcpTools) {
        ChatClient chatClient = builder.defaultSystem(SYSTEM_PROMPT).build();
        return new McpChatService(chatClient, mcpTools);
    }
}
