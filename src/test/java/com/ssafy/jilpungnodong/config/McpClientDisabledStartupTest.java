package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.service.chat.McpChatAssistant;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * 인제스트 배치처럼 --spring.ai.mcp.client.enabled=false 로 띄워도 기동이 깨지지 않는지 확인한다.
 * 클라이언트가 꺼지면 SyncMcpToolCallbackProvider 가 없으므로 McpChatAssistant 빈도 만들지 않아야 한다.
 */
@SpringBootTest(properties = "spring.ai.mcp.client.enabled=false")
class McpClientDisabledStartupTest {

    @Autowired ApplicationContext context;
    @Autowired McpClientShutdownLifecycle shutdown;

    @Test
    @DisplayName("MCP 클라이언트를 끄면 컨텍스트가 뜨고, 클라이언트 빈과 McpChatAssistant 빈은 만들어지지 않는다")
    void contextStartsWithoutMcpClient() {
        assertThat(context.getBeansOfType(SyncMcpToolCallbackProvider.class)).isEmpty();
        assertThat(context.getBeansOfType(McpChatAssistant.class)).isEmpty();
    }

    @Test
    @DisplayName("클라이언트가 없어도 종료용 라이프사이클은 오류 없이 시작하고 멈춘다(두 번 멈춰도 같다)")
    void shutdownLifecycleToleratesNoClient() {
        assertThat(shutdown.isRunning()).isTrue();

        assertThatCode(() -> {
            shutdown.stop();
            shutdown.stop();
        }).doesNotThrowAnyException();
        assertThat(shutdown.isRunning()).isFalse();
    }
}
