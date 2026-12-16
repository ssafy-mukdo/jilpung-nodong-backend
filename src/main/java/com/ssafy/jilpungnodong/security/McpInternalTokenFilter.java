package com.ssafy.jilpungnodong.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * X-Mcp-Internal-Token 헤더가 맞으면 ROLE_MCP_INTERNAL 로 인증한다. 틀리거나 없으면 아무것도 하지 않고
 * 넘겨서(익명) 뒤쪽 인가 단계가 401 로 막는다. 빈이 아니라 체인 안에서 new 로 만든다(서블릿 전역 등록 방지).
 */
public class McpInternalTokenFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Mcp-Internal-Token";
    public static final String ROLE = "MCP_INTERNAL";

    private final McpInternalToken token;

    public McpInternalTokenFilter(McpInternalToken token) {
        this.token = token;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (token.matches(request.getHeader(HEADER))) {
            SecurityContext context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                    "mcp-internal",
                    null,
                    List.of(new SimpleGrantedAuthority("ROLE_" + ROLE))
            ));
            SecurityContextHolder.setContext(context);
        }

        chain.doFilter(request, response);
    }

    // STATELESS 라 SSE(비동기) 재디스패치 때는 SecurityContext 가 비어 있다. 다시 헤더로 인증해야 인가가 통과한다.
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected boolean shouldNotFilterErrorDispatch() {
        return false;
    }
}
