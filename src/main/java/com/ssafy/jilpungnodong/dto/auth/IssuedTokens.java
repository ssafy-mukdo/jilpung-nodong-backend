package com.ssafy.jilpungnodong.dto.auth;

public record IssuedTokens(TokenResponse response, String refreshToken) {

    @Override
    public String toString() {
        return "IssuedTokens[REDACTED]";
    }
}
