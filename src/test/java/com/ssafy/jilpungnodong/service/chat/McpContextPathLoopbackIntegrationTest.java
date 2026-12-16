package com.ssafy.jilpungnodong.service.chat;

import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.security.McpInternalToken;
import com.ssafy.jilpungnodong.security.McpInternalTokenFilter;
import com.ssafy.jilpungnodong.service.search.CounselCaseSearchService;
import com.ssafy.jilpungnodong.service.search.RulingSearchService;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static com.ssafy.jilpungnodong.support.SearchMatchFixtures.faq;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 서버 컨텍스트 경로(server.servlet.context-path=/app)가 있어도 루프백 MCP 호출이 끝까지 되는지 확인한다.
 * MCP 서버는 /app/mcp 에서 응답하고, 접속 주소는 origin 만(http://localhost:PORT), 엔드포인트는 컨텍스트 경로를 포함한
 * 전체 경로다. 엔드포인트는 application.yaml 의 식을 그대로 넣어, 컨텍스트 경로와 /mcp 경로를 따라가는 것까지 함께 본다.
 * 내부 토큰은 /app/mcp 로 가는 요청에만 붙으므로, 도구 호출이 성공하면 토큰이 바른 경로에 붙은 것이다.
 *
 * 컨텍스트가 하나 더 뜬다. 포트는 McpLoopbackIntegrationTest 와 다른 빈 포트를 쓴다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class McpContextPathLoopbackIntegrationTest {

    private static final int PORT = freePort();

    private static final String CONTEXT_PATH = "/app";

    private static final String INITIALIZE = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26",\
            "capabilities":{},"clientInfo":{"name":"context-path-test","version":"1"}}}""";

    @DynamicPropertySource
    static void mcpProperties(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> PORT);
        registry.add("server.servlet.context-path", () -> CONTEXT_PATH);
        registry.add("spring.ai.mcp.server.protocol", () -> "STREAMABLE");
        registry.add("spring.ai.mcp.client.initialized", () -> "false");
        registry.add("spring.ai.mcp.client.streamable-http.connections.self.url", () -> "http://localhost:" + PORT);
        // application.yaml 과 같은 식. 테스트 yaml 이 main yaml 을 가려서 여기서 직접 준다.
        registry.add("spring.ai.mcp.client.streamable-http.connections.self.endpoint",
                () -> "${server.servlet.context-path:}${spring.ai.mcp.server.streamable-http.mcp-endpoint:/mcp}");
    }

    @MockitoBean CounselCaseSearchService counselCaseSearch;
    @MockitoBean RulingSearchService rulingSearch;
    @MockitoBean ChatRoomAccessVerifier accessVerifier;

    @Autowired SyncMcpToolCallbackProvider provider;
    @Autowired McpInternalToken internalToken;

    private final HttpClient http = HttpClient.newHttpClient();

    private int post(String path, String token) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + path))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(INITIALIZE));
        if (token != null) {
            request.header(McpInternalTokenFilter.HEADER, token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    @Test
    @DisplayName("컨텍스트 경로 아래 /app/mcp 는 토큰 없이 401, 맞는 토큰이면 200 이고, 컨텍스트 밖 /mcp 는 없다(404)")
    void endpointUnderContextPath() throws Exception {
        assertThat(post("/app/mcp", null)).isEqualTo(401);
        assertThat(post("/app/mcp", "wrong-token")).isEqualTo(401);
        assertThat(post("/app/mcp", internalToken.value())).isEqualTo(200);
        assertThat(post("/mcp", internalToken.value())).isEqualTo(404);
    }

    @Test
    @DisplayName("컨텍스트 경로 아래에서도 JWT 체인은 그대로라 /app/api/v1 은 인증 없이 401 이다")
    void apiStillRequiresJwt() throws Exception {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/app/api/v1/members/me")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("MCP 클라이언트가 /app/mcp 로 접속해 도구를 찾고(토큰이 바른 경로에 붙었다) 도구 호출이 끝까지 성공한다")
    void toolCallSucceedsEndToEnd() {
        assertThat(Arrays.stream(provider.getToolCallbacks()).map(c -> c.getToolDefinition().name()))
                .containsExactlyInAnyOrder("search_cases", "search_rulings");

        when(accessVerifier.isOwner(101L, 7L)).thenReturn(true);
        when(counselCaseSearch.search("연차 수당", 2)).thenReturn(List.of(
                faq(1L, "연차 수당", "연차를 쓰지 않으면 수당을 받을 수 있습니다.", 0.91)));
        SourceCollector collector = new SourceCollector();
        ToolCallback callback = Arrays.stream(provider.getToolCallbacks())
                .filter(c -> c.getToolDefinition().name().equals("search_cases"))
                .findFirst().orElseThrow();

        String result = new CollectingToolCallback(callback, collector).call(
                "{\"query\":\"연차 수당\",\"limit\":2}",
                new ToolContext(Map.of("roomId", 101L, "memberId", 7L)));

        assertThat(result).contains("연차 수당");
        verify(accessVerifier).isOwner(101L, 7L);
        verify(counselCaseSearch).search("연차 수당", 2);
        assertThat(collector.snapshot()).extracting(SourceItem::type, SourceItem::id, SourceItem::sourceName)
                .containsExactly(tuple("FAQ", 1L, "faq"));
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
