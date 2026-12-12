package com.ssafy.jilpungnodong.security;

import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.response.ErrorResponse;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;

@Component
@RequiredArgsConstructor
public class SecurityErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ObjectMapper objectMapper;

    @Override
    public void commence(
            HttpServletRequest request,
            HttpServletResponse response,
            AuthenticationException exception
    ) throws IOException {
        ErrorCode code = ErrorCode.UNAUTHORIZED;

        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof JwtValidationException validation
                    && validation.getErrors().stream().anyMatch(error ->
                            "ACCESS_TOKEN_EXPIRED".equals(error.getErrorCode()))) {
                code = ErrorCode.ACCESS_TOKEN_EXPIRED;
                break;
            }
        }

        response.setHeader("WWW-Authenticate", "Bearer");
        write(response, code);
    }

    @Override
    public void handle(
            HttpServletRequest request,
            HttpServletResponse response,
            AccessDeniedException exception
    ) throws IOException {
        write(response, ErrorCode.FORBIDDEN);
    }

    public void rejectCorsRequest(ServerHttpResponse response) throws IOException {
        response.setStatusCode(ErrorCode.FORBIDDEN.getStatus());
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        response.getBody().write(objectMapper.writeValueAsBytes(ErrorResponse.of(ErrorCode.FORBIDDEN)));
        response.flush();
    }

    private void write(HttpServletResponse response, ErrorCode code) throws IOException {
        response.setStatus(code.getStatus().value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write(objectMapper.writeValueAsString(ErrorResponse.of(code)));
    }
}
