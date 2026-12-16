package com.ssafy.jilpungnodong.config;

import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.McpConnectionInfo;
import org.springframework.ai.mcp.McpToolFilter;

import static org.assertj.core.api.Assertions.assertThat;

class ChatClientConfigTest {

    private final McpToolFilter filter = new ChatClientConfig().mcpSelfOnlyToolFilter();

    private static McpConnectionInfo connection(String title) {
        McpSchema.Implementation clientInfo = title == null ? null : new McpSchema.Implementation("client", title, "1");
        return new McpConnectionInfo(null, clientInfo, null);
    }

    private static McpSchema.Tool tool(String name) {
        return McpSchema.Tool.builder()
                .name(name)
                .description("테스트용 도구")
                .build();
    }

    @Test
    @DisplayName("자기 자신(self) 연결의 도구만 모델에 노출한다")
    void selfConnectionPasses() {
        // SDK 가 클라이언트 정보의 title 에 application.yaml 의 연결 이름을 넣는다.
        assertThat(connection("self").clientInfo().title()).isEqualTo("self");

        assertThat(filter.test(connection("self"), tool("search_cases"))).isTrue();
    }

    @Test
    @DisplayName("다른 이름의 연결은 도구를 모델에 노출하지 않는다(그 서버로 roomId/memberId 가 새지 않는다)")
    void otherConnectionIsRejected() {
        assertThat(filter.test(connection("other-server"), tool("search_cases"))).isFalse();
        assertThat(filter.test(connection("Self"), tool("search_cases"))).isFalse();
        assertThat(filter.test(connection("self-copy"), tool("search_cases"))).isFalse();
    }

    @Test
    @DisplayName("연결 정보나 클라이언트 정보(title)가 없으면 노출하지 않는다")
    void missingInfoIsRejected() {
        assertThat(filter.test(null, tool("search_cases"))).isFalse();
        assertThat(filter.test(connection(null), tool("search_cases"))).isFalse();
        assertThat(filter.test(
                new McpConnectionInfo(null, new McpSchema.Implementation("client", "1"), null),
                tool("search_cases")
        )).isFalse();
    }
}
