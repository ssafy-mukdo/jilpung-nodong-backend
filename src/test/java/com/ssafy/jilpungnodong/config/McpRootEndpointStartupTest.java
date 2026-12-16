package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.JilpungNodongBackendApplication;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Streamable 엔드포인트를 / 로 두면 토큰 체인이 모든 요청을 잡아 기존 API 가 전부 막힌다. 그래서 기동 단계에서 실패해야 한다.
 * 컨텍스트가 실제로 뜨지 않는 것을 보려고 SpringApplicationBuilder 로 직접 기동한다(포트는 임의 포트).
 */
class McpRootEndpointStartupTest {

    private ConfigurableApplicationContext run(String mcpEndpoint) {
        return new SpringApplicationBuilder(JilpungNodongBackendApplication.class)
                .web(WebApplicationType.SERVLET)
                .properties(
                        "server.port=0",
                        "spring.ai.mcp.server.streamable-http.mcp-endpoint=" + mcpEndpoint)
                .run();
    }

    @Test
    @DisplayName("Streamable 엔드포인트가 / 이면 기동이 IllegalStateException 으로 실패한다")
    void rootEndpointFailsStartup() {
        assertThatThrownBy(() -> run("/"))
                .hasRootCauseInstanceOf(IllegalStateException.class)
                .rootCause()
                .hasMessageContaining("spring.ai.mcp.server.streamable-http.mcp-endpoint")
                .hasMessageContaining("/");
    }

    @Test
    @DisplayName("대조군: 전용 경로(/custom-mcp)면 같은 방식으로 정상 기동한다")
    void customEndpointStarts() {
        try (ConfigurableApplicationContext context = run("/custom-mcp")) {
            assertThat(context.isActive()).isTrue();
        }
    }
}
