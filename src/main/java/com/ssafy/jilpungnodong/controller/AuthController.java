package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.auth.IssuedTokens;
import com.ssafy.jilpungnodong.dto.auth.LoginRequest;
import com.ssafy.jilpungnodong.dto.auth.TokenResponse;
import com.ssafy.jilpungnodong.response.ApiResponse;
import com.ssafy.jilpungnodong.security.jwt.JwtProperties;
import com.ssafy.jilpungnodong.service.AuthService;

import jakarta.validation.Valid;
import java.time.Duration;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final JwtProperties properties;

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<TokenResponse>> login(@Valid @RequestBody LoginRequest request) {
        return tokenResponse(authService.login(request));
    }

    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<TokenResponse>> refresh(
            @CookieValue(name = "refresh_token", required = false) String refreshToken
    ) {
        return tokenResponse(authService.refresh(refreshToken));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = "refresh_token", required = false) String refreshToken
    ) {
        authService.logout(refreshToken);

        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO).toString())
                .build();
    }

    private ResponseEntity<ApiResponse<TokenResponse>> tokenResponse(IssuedTokens tokens) {
        return ResponseEntity.ok()
                .header(HttpHeaders.SET_COOKIE, cookie(tokens.refreshToken(), properties.refreshTokenTtl()).toString())
                .body(ApiResponse.ok(tokens.response()));
    }

    private ResponseCookie cookie(String value, Duration maxAge) {
        return ResponseCookie.from("refresh_token", value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Lax")
                .path("/api/v1/auth")
                .maxAge(maxAge)
                .build();
    }
}
