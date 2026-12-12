package com.ssafy.jilpungnodong.security.jwt;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "jwt")
public record JwtProperties(
        String secret,
        String issuer,
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        boolean cookieSecure,
        List<String> allowedOrigins
) {

    public JwtProperties {
        if (secret == null || secret.isBlank() || issuer == null || issuer.isBlank()) {
            throw new IllegalArgumentException("JWT 서명 키와 issuer를 설정해야 합니다");
        }

        if (accessTokenTtl == null || accessTokenTtl.isNegative() || accessTokenTtl.isZero()
                || refreshTokenTtl == null || refreshTokenTtl.isNegative() || refreshTokenTtl.isZero()) {
            throw new IllegalArgumentException("토큰 유효기간은 양수여야 합니다");
        }

        if (allowedOrigins == null || allowedOrigins.isEmpty() || allowedOrigins.contains("*")) {
            throw new IllegalArgumentException("허용 출처를 명시해야 합니다");
        }
    }
}
