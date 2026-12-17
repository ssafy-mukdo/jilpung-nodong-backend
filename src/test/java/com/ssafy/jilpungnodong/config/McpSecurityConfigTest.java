package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.security.McpInternalToken;
import com.ssafy.jilpungnodong.security.McpInternalTokenFilter;
import com.ssafy.jilpungnodong.security.McpSelfEndpointMatcher;

import java.net.URI;
import java.net.http.HttpRequest;

import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class McpSecurityConfigTest {

    private final McpSecurityConfig config = new McpSecurityConfig();

    @Test
    @DisplayName("기본 설정이면 Streamable(/mcp), SSE(/sse), SSE 메시지(/mcp/message) 경로와 하위 경로를 모두 잡는다")
    void defaultPatterns() {
        assertThat(McpSecurityConfig.matcherPatterns("/mcp", "/sse", "/mcp/message")).containsExactly(
                "/mcp",
                "/mcp/**",
                "/sse",
                "/sse/**",
                "/mcp/message",
                "/mcp/message/**"
        );
    }

    @Test
    @DisplayName("엔드포인트를 바꾸면 바뀐 경로를 잡는다")
    void patternsFollowCustomEndpoints() {
        assertThat(McpSecurityConfig.matcherPatterns("/custom-mcp", "/events", "/custom-mcp/msg")).containsExactly(
                "/custom-mcp",
                "/custom-mcp/**",
                "/events",
                "/events/**",
                "/custom-mcp/msg",
                "/custom-mcp/msg/**"
        );
    }

    @Test
    @DisplayName("끝의 / 는 빼고 앞의 / 가 없으면 붙인다")
    void patternsNormalizeSlashes() {
        assertThat(McpSecurityConfig.matcherPatterns("/mcp/", "sse", "  /api/mcp// ")).containsExactly(
                "/mcp",
                "/mcp/**",
                "/sse",
                "/sse/**",
                "/api/mcp",
                "/api/mcp/**"
        );
    }

    @Test
    @DisplayName("같은 경로가 겹쳐도 패턴은 한 번만 넣는다")
    void patternsAreDeduplicated() {
        assertThat(McpSecurityConfig.matcherPatterns("/mcp", "/mcp", "/mcp"))
                .containsExactly("/mcp", "/mcp/**");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/", "//", "", "   "})
    @DisplayName("Streamable 엔드포인트가 비어 있거나 / 이면 기동 단계에서 IllegalStateException 으로 막는다")
    void rejectsRootOrBlankStreamableEndpoint(String mcpEndpoint) {
        assertThatThrownBy(() -> McpSecurityConfig.matcherPatterns(mcpEndpoint, "/sse", "/mcp/message"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.ai.mcp.server.streamable-http.mcp-endpoint")
                .hasMessageContaining("/");
    }

    @Test
    @DisplayName("Streamable 엔드포인트가 null 이어도 같은 오류로 막는다")
    void rejectsNullStreamableEndpoint() {
        assertThatThrownBy(() -> McpSecurityConfig.matcherPatterns(null, "/sse", "/mcp/message"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("SSE 쪽 엔드포인트가 / 이면 막고, 비어 있으면 건너뛴다")
    void sseEndpointRootRejectedBlankSkipped() {
        assertThatThrownBy(() -> McpSecurityConfig.matcherPatterns("/mcp", "/", "/mcp/message"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.ai.mcp.server.sse-endpoint");
        assertThatThrownBy(() -> McpSecurityConfig.matcherPatterns("/mcp", "/sse", "/"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("spring.ai.mcp.server.sse-message-endpoint");

        assertThat(McpSecurityConfig.matcherPatterns("/mcp", "", null)).containsExactly("/mcp", "/mcp/**");
    }

    @Test
    @DisplayName("체인 빈 메서드는 http 를 건드리기 전에 잘못된 경로 설정으로 실패한다")
    void filterChainFailsFastBeforeTouchingHttp() {
        // http 로 null 을 넘겨도 NPE 가 아니라 IllegalStateException 이어야 한다 = 검증이 http 사용보다 먼저다.
        assertThatThrownBy(() -> config.mcpSecurityFilterChain(
                null,
                new McpInternalToken("shared-secret"),
                "/",
                "/sse",
                "/mcp/message"
        )).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("mcp-endpoint");
    }

    private HttpRequest.Builder customize(McpInternalToken token, String origin, String selfEndpoint, String target) {
        McpSyncHttpClientRequestCustomizer customizer =
                config.mcpInternalAuthCustomizer(token, new McpSelfEndpointMatcher(origin, selfEndpoint));
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(target));
        customizer.customize(builder, "POST", URI.create(target), "{}", null);

        return builder;
    }

    @Test
    @DisplayName("자기 자신에게 가는 요청에만 내부 토큰 헤더를 붙인다")
    void headerOnlyForSelf() {
        McpInternalToken token = new McpInternalToken("shared-secret");

        HttpRequest toSelf = customize(token, "http://localhost:8080", "/mcp", "http://localhost:8080/mcp").build();
        assertThat(toSelf.headers().firstValue(McpInternalTokenFilter.HEADER)).contains("shared-secret");
    }

    @Test
    @DisplayName("컨텍스트 경로가 있으면 전체 경로(/app/mcp)로 가는 요청에만 토큰을 붙인다")
    void headerWithContextPath() {
        McpInternalToken token = new McpInternalToken("shared-secret");

        HttpRequest toSelf = customize(
                token,
                "http://localhost:8080",
                "/app/mcp",
                "http://localhost:8080/app/mcp"
        ).build();
        assertThat(toSelf.headers().firstValue(McpInternalTokenFilter.HEADER)).contains("shared-secret");

        HttpRequest withoutContext = customize(
                token,
                "http://localhost:8080",
                "/app/mcp",
                "http://localhost:8080/mcp"
        ).build();
        assertThat(withoutContext.headers().firstValue(McpInternalTokenFilter.HEADER)).isEmpty();
    }

    @Test
    @DisplayName("다른 호스트, 포트, 스킴, 경로로 가는 요청에는 토큰이 새지 않는다")
    void noHeaderForOthers() {
        McpInternalToken token = new McpInternalToken("shared-secret");

        for (String target : new String[] {
                "http://other.example.com:8080/mcp",
                "http://localhost:9999/mcp",
                "https://localhost:8080/mcp",
                "http://localhost:8080/api/v1/members/me",
                "http://localhost:8080/mcp/%2e%2e/api",
                "http://localhost:8080/mcpx"
        }) {
            HttpRequest request = customize(token, "http://localhost:8080", "/mcp", target).build();
            assertThat(request.headers().firstValue(McpInternalTokenFilter.HEADER)).as(target).isEmpty();
        }
    }

    @Test
    @DisplayName("자기 자신 주소가 설정되지 않았거나 엔드포인트가 / 이면 어떤 요청에도 토큰을 붙이지 않는다")
    void noHeaderWhenSelfUnset() {
        McpInternalToken token = new McpInternalToken("shared-secret");

        HttpRequest unset = customize(token, "", "/mcp", "http://localhost:8080/mcp").build();
        assertThat(unset.headers().firstValue(McpInternalTokenFilter.HEADER)).isEmpty();

        HttpRequest root = customize(token, "http://localhost:8080", "/", "http://localhost:8080/mcp").build();
        assertThat(root.headers().firstValue(McpInternalTokenFilter.HEADER)).isEmpty();
    }
}
