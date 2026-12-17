package com.ssafy.jilpungnodong.config;

import java.util.List;

import io.modelcontextprotocol.client.McpSyncClient;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * 종료 때 MCP 클라이언트를 웹 서버의 정상 종료(graceful shutdown)보다 먼저 닫는다.
 *
 * 루프백 클라이언트는 자기 서버의 /mcp 에 GET(SSE) 스트림을 열어 둔다. 이 스트림이 살아 있으면 Tomcat 은 진행 중인
 * 요청이 남았다고 보고 정상 종료를 server.shutdown 대기 시간(기본 30초)만큼 기다린 뒤에야 포기한다.
 * 클라이언트 빈은 일반 빈이라 웹 서버 정상 종료 단계(WebServerGracefulShutdownLifecycle)가 끝난 다음에야 닫혀서
 * 이 대기를 막지 못한다. 그래서 가장 높은 phase 로 두어, 종료 때 가장 먼저 멈추게 한다(높은 phase 부터 멈춘다).
 *
 * 클라이언트가 없거나(spring.ai.mcp.client.enabled=false) 하나도 설정되지 않았거나 이미 닫혀 있어도 오류 없이 넘어간다.
 * 한 클라이언트를 닫다 실패해도 나머지는 계속 닫고, 종료를 막지 않는다. 나중에 자동 구성이 같은 클라이언트를 다시
 * close() 해도 안전하다.
 */
@Slf4j
@Component
public class McpClientShutdownLifecycle implements SmartLifecycle {

    // WebServerGracefulShutdownLifecycle(Integer.MAX_VALUE - 1024) 보다 커야 먼저 멈춘다.
    static final int PHASE = Integer.MAX_VALUE;

    private final ObjectProvider<List<McpSyncClient>> clients;
    private volatile boolean running;

    public McpClientShutdownLifecycle(ObjectProvider<List<McpSyncClient>> clients) {
        this.clients = clients;
    }

    @Override
    public void start() {
        // isRunning() 이 true 여야 컨테이너가 종료 때 stop() 을 부른다.
        running = true;
    }

    @Override
    public void stop() {
        running = false;
        List<McpSyncClient> toClose = clients.getIfAvailable();
        if (toClose == null) {
            return;
        }

        for (McpSyncClient client : toClose) {
            try {
                client.closeGracefully();
            } catch (RuntimeException e) {
                log.warn("MCP 클라이언트를 닫다가 실패했습니다. 종료는 계속합니다.", e);
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public int getPhase() {
        return PHASE;
    }
}
