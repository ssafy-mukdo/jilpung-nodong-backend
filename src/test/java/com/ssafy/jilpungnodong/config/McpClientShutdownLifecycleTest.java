package com.ssafy.jilpungnodong.config;

import java.util.List;

import io.modelcontextprotocol.client.McpSyncClient;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class McpClientShutdownLifecycleTest {

    // 웹 서버 정상 종료 단계(WebServerGracefulShutdownLifecycle)의 phase 는 Integer.MAX_VALUE - 1024 다.
    private static final int WEB_SERVER_GRACEFUL_SHUTDOWN_PHASE = Integer.MAX_VALUE - 1024;

    @SuppressWarnings("unchecked")
    private static ObjectProvider<List<McpSyncClient>> provider(List<McpSyncClient> clients) {
        ObjectProvider<List<McpSyncClient>> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(clients);
        return provider;
    }

    @Test
    @DisplayName("종료 때 웹 서버 정상 종료보다 먼저 멈추도록 phase 가 더 크다")
    void stopsBeforeWebServerGracefulShutdown() {
        McpClientShutdownLifecycle lifecycle = new McpClientShutdownLifecycle(provider(List.of()));

        assertThat(lifecycle.getPhase()).isGreaterThan(WEB_SERVER_GRACEFUL_SHUTDOWN_PHASE);
    }

    @Test
    @DisplayName("start 해야 실행 중이 되고(그래야 컨테이너가 stop 을 부른다) stop 하면 실행 중이 아니다")
    void runningFlag() {
        McpClientShutdownLifecycle lifecycle = new McpClientShutdownLifecycle(provider(List.of()));
        assertThat(lifecycle.isRunning()).isFalse();

        lifecycle.start();
        assertThat(lifecycle.isRunning()).isTrue();

        lifecycle.stop();
        assertThat(lifecycle.isRunning()).isFalse();
    }

    @Test
    @DisplayName("멈출 때 모든 MCP 클라이언트를 정상 종료한다")
    void closesAllClients() {
        McpSyncClient first = mock(McpSyncClient.class);
        McpSyncClient second = mock(McpSyncClient.class);
        McpClientShutdownLifecycle lifecycle = new McpClientShutdownLifecycle(provider(List.of(first, second)));
        lifecycle.start();

        lifecycle.stop();

        verify(first).closeGracefully();
        verify(second).closeGracefully();
    }

    @Test
    @DisplayName("클라이언트 빈이 없거나(클라이언트 비활성) 하나도 설정되지 않아도 오류 없이 넘어간다")
    void toleratesNoClients() {
        assertThatCode(() -> new McpClientShutdownLifecycle(provider(null)).stop()).doesNotThrowAnyException();
        assertThatCode(() -> new McpClientShutdownLifecycle(provider(List.of())).stop()).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("한 클라이언트를 닫다 실패해도 나머지는 계속 닫고 예외를 밖으로 내지 않는다")
    void failureDoesNotStopOthers() {
        McpSyncClient broken = mock(McpSyncClient.class);
        McpSyncClient healthy = mock(McpSyncClient.class);
        when(broken.closeGracefully()).thenThrow(new IllegalStateException("close failed"));
        McpClientShutdownLifecycle lifecycle = new McpClientShutdownLifecycle(provider(List.of(broken, healthy)));
        lifecycle.start();

        assertThatCode(lifecycle::stop).doesNotThrowAnyException();

        verify(healthy).closeGracefully();
        assertThat(lifecycle.isRunning()).isFalse();
    }

    @Test
    @DisplayName("두 번 멈춰도 안전하다(나중에 자동 구성이 같은 클라이언트를 다시 닫아도 같다)")
    void doubleStopIsSafe() {
        McpSyncClient client = mock(McpSyncClient.class);
        McpClientShutdownLifecycle lifecycle = new McpClientShutdownLifecycle(provider(List.of(client)));
        lifecycle.start();

        assertThatCode(() -> {
            lifecycle.stop();
            lifecycle.stop();
        }).doesNotThrowAnyException();

        // 이 클래스는 stop 마다 closeGracefully 를 다시 부른다. 이미 닫힌 클라이언트에 다시 불러도 오류가 없어야 한다는 점이 계약이다.
        verify(client, times(2)).closeGracefully();
        verify(client, never()).close();
    }
}
