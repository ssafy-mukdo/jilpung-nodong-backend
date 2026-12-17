package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.security.McpInternalToken;
import com.ssafy.jilpungnodong.security.McpInternalTokenFilter;
import com.ssafy.jilpungnodong.security.McpSelfEndpointMatcher;

import java.util.LinkedHashSet;
import java.util.Set;

import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;

/**
 * /mcp 전용 보안 체인. 기존 JWT 체인(SecurityConfig)은 건드리지 않고, 더 높은 우선순위의 체인을 따로 둔다.
 * 인증은 헤더 X-Mcp-Internal-Token 하나뿐이다(사용자 JWT 아님).
 */
@Slf4j
@Configuration
public class McpSecurityConfig {

    /** 비어 있으면 기동 시 무작위 토큰(fail closed). 기본값은 자바에 둔다 — 테스트 yaml 이 main yaml 을 가리기 때문. */
    @Bean
    McpInternalToken mcpInternalToken(@Value("${mcp.internal-token:}") String configured) {
        McpInternalToken token = new McpInternalToken(configured);
        if (token.generated()) {
            log.info("mcp.internal-token 이 비어 있어 무작위 토큰을 생성했습니다(이 프로세스의 /mcp 루프백 전용).");
        }

        return token;
    }

    /**
     * 토큰 체인이 잡는 경로는 서버 설정을 따른다. 경로를 바꿔도 체인이 계속 앞에 서도록 하드코딩하지 않고 같은 프로퍼티에서
     * 매처를 만든다. Streamable 엔드포인트(spring.ai.mcp.server.streamable-http.mcp-endpoint)뿐 아니라 SSE 방식의
     * 엔드포인트(sse-endpoint, sse-message-endpoint)도 잡는다. 프로토콜이 SSE 로 떨어져도 사용자 JWT 만으로
     * 도구 서버에 닿지 못하게 하기 위함이다. 모두 컨텍스트 경로를 뺀 경로다.
     */
    @Bean
    @Order(Ordered.HIGHEST_PRECEDENCE)
    SecurityFilterChain mcpSecurityFilterChain(
            HttpSecurity http,
            McpInternalToken token,
            @Value("${spring.ai.mcp.server.streamable-http.mcp-endpoint:/mcp}") String mcpEndpoint,
            @Value("${spring.ai.mcp.server.sse-endpoint:/sse}") String sseEndpoint,
            @Value("${spring.ai.mcp.server.sse-message-endpoint:/mcp/message}") String sseMessageEndpoint
    ) throws Exception {
        // 잘못된 경로 설정은 http 를 건드리기 전에 기동 단계에서 막는다.
        String[] patterns = matcherPatterns(mcpEndpoint, sseEndpoint, sseMessageEndpoint);

        http
                .securityMatcher(patterns)
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().hasRole(McpInternalTokenFilter.ROLE))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .addFilterBefore(new McpInternalTokenFilter(token), BasicAuthenticationFilter.class);

        return http.build();
    }

    /**
     * 각 엔드포인트 자신과 그 하위 경로를 모두 잡는다. 앞의 / 는 보정하고 끝의 / 는 뺀다.
     * Streamable 엔드포인트가 비어 있거나 / 이면 기동을 막는다. 이 체인이 모든 요청을 잡아 기존 API 가 전부 내부 토큰을 요구하게 되기 때문이다.
     * SSE 쪽 엔드포인트는 비어 있으면 건너뛰고, / 이면 같은 이유로 막는다.
     */
    static String[] matcherPatterns(String mcpEndpoint, String sseEndpoint, String sseMessageEndpoint) {
        Set<String> patterns = new LinkedHashSet<>();
        addPatterns(patterns, "spring.ai.mcp.server.streamable-http.mcp-endpoint", mcpEndpoint, true);
        addPatterns(patterns, "spring.ai.mcp.server.sse-endpoint", sseEndpoint, false);
        addPatterns(patterns, "spring.ai.mcp.server.sse-message-endpoint", sseMessageEndpoint, false);
        return patterns.toArray(String[]::new);
    }

    private static void addPatterns(Set<String> patterns, String property, String configured, boolean required) {
        String endpoint = configured == null ? "" : configured.trim();
        while (endpoint.endsWith("/")) {
            endpoint = endpoint.substring(0, endpoint.length() - 1);
        }

        if (endpoint.isEmpty()) {
            // 끝의 / 를 뺀 결과가 비었다는 건 원래 값이 비었거나 "/" 뿐이었다는 뜻이다.
            if (required || !(configured == null || configured.isBlank())) {
                throw new IllegalStateException(property + " 는 비어 있거나 / 일 수 없습니다. /mcp 처럼 전용 경로를 지정하세요. "
                        + "(/ 로 두면 모든 요청이 내부 토큰 체인으로 가서 기존 API 가 막힙니다.)");
            }
            return;
        }

        if (!endpoint.startsWith("/")) {
            endpoint = "/" + endpoint;
        }
        patterns.add(endpoint);
        patterns.add(endpoint + "/**");
    }

    /**
     * 자기 자신 접속 주소는 origin(connections.self.url)과 컨텍스트 경로를 포함한 전체 엔드포인트 경로(connections.self.endpoint)다.
     * 기본 엔드포인트는 자바에도 둔다 — 테스트 yaml 이 main yaml 을 가리기 때문. 값은 MCP 클라이언트 기본값(/mcp)과 같다.
     */
    @Bean
    McpSelfEndpointMatcher mcpSelfEndpointMatcher(
            @Value("${spring.ai.mcp.client.streamable-http.connections.self.url:}") String selfUrl,
            @Value("${spring.ai.mcp.client.streamable-http.connections.self.endpoint:/mcp}") String selfEndpoint
    ) {
        return new McpSelfEndpointMatcher(selfUrl, selfEndpoint);
    }

    /**
     * MCP 클라이언트 요청에 내부 토큰을 붙인다. 목적지가 자기 자신(connections.self.url + endpoint)일 때만 붙인다.
     * 설정이 바뀌어 다른 MCP 서버로 요청이 나가도 토큰이 새지 않게 하기 위함이다.
     */
    @Bean
    McpSyncHttpClientRequestCustomizer mcpInternalAuthCustomizer(McpInternalToken token, McpSelfEndpointMatcher self) {
        return (builder, method, endpoint, body, context) -> {
            if (self.isSelf(endpoint)) {
                builder.header(McpInternalTokenFilter.HEADER, token.value());
            }
        };
    }
}
