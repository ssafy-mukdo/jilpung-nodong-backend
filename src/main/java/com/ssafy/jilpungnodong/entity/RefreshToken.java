package com.ssafy.jilpungnodong.entity;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class RefreshToken extends BaseEntity {

    private Long refreshTokenId;

    private Long memberId;

    private String tokenHash;

    private Instant expiresAt;

    public static RefreshToken create(Long memberId, String tokenHash, Instant expiresAt) {
        return RefreshToken.builder()
                .memberId(memberId)
                .tokenHash(tokenHash)
                .expiresAt(expiresAt)
                .build();
    }
}
