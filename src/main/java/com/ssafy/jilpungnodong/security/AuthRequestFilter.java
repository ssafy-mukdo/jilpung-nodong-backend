package com.ssafy.jilpungnodong.security;

import com.ssafy.jilpungnodong.security.jwt.JwtProperties;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.filter.OncePerRequestFilter;

public class AuthRequestFilter extends OncePerRequestFilter {

    private final JwtProperties properties;
    private final SecurityErrorHandler errorHandler;

    public AuthRequestFilter(JwtProperties properties, SecurityErrorHandler errorHandler) {
        this.properties = properties;
        this.errorHandler = errorHandler;
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain chain
    ) throws ServletException, IOException {
        String path = request.getServletPath();

        if (path.isEmpty()) {
            path = request.getRequestURI().substring(request.getContextPath().length());
        }

        boolean cookieMutation = "POST".equals(request.getMethod())
                && ("/api/v1/auth/refresh".equals(path) || "/api/v1/auth/logout".equals(path));

        if (cookieMutation) {
            String origin = request.getHeader("Origin");

            if (!"XMLHttpRequest".equals(request.getHeader("X-Requested-With"))
                    || (origin != null && !properties.allowedOrigins().contains(origin))) {
                errorHandler.handle(request, response, new AccessDeniedException("허용되지 않은 쿠키 요청"));
                return;
            }
        }

        chain.doFilter(request, response);
    }
}
