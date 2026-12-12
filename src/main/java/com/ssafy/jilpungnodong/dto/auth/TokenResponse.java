package com.ssafy.jilpungnodong.dto.auth;

public record TokenResponse(String accessToken, String tokenType, long expiresIn) {
}
