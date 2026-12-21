package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.auth.IssuedTokens;
import com.ssafy.jilpungnodong.dto.auth.LoginRequest;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.entity.RefreshToken;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.mapper.RefreshTokenMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtProperties;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.HexFormat;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final MemberMapper memberMapper;
    private final RefreshTokenMapper refreshTokenMapper;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;
    private final JwtProperties properties;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();
    private final String dummyPasswordHash;

    public AuthService(
            MemberMapper memberMapper,
            RefreshTokenMapper refreshTokenMapper,
            PasswordEncoder passwordEncoder,
            JwtTokenProvider tokenProvider,
            JwtProperties properties,
            Clock clock
    ) {
        this.memberMapper = memberMapper;
        this.refreshTokenMapper = refreshTokenMapper;
        this.passwordEncoder = passwordEncoder;
        this.tokenProvider = tokenProvider;
        this.properties = properties;
        this.clock = clock;
        this.dummyPasswordHash = passwordEncoder.encode("dummy-password-for-timing");
    }

    @Transactional
    public IssuedTokens login(LoginRequest request) {
        if (request.password().getBytes(StandardCharsets.UTF_8).length > 72) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        Member member = memberMapper.findByEmail(MemberService.normalizeEmail(request.email()));
        boolean matches = passwordEncoder.matches(
                request.password(),
                member == null ? dummyPasswordHash : member.getPassword()
        );
        if (member == null || !matches) {
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }

        String rawToken = newRefreshToken();
        refreshTokenMapper.upsert(createRefreshToken(member.getMemberId(), rawToken));

        return new IssuedTokens(tokenProvider.issue(member.getMemberId(), member.getTokenVersion()), rawToken);
    }

    @Transactional
    public IssuedTokens refresh(String rawToken) {
        validateTokenFormat(rawToken);

        String oldHash = hash(rawToken);
        RefreshToken previous = refreshTokenMapper.findByHash(oldHash);

        if (previous == null || !previous.getExpiresAt().isAfter(clock.instant())) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        Member member = memberMapper.findById(previous.getMemberId());

        if (member == null) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        String nextRawToken = newRefreshToken();
        RefreshToken next = createRefreshToken(previous.getMemberId(), nextRawToken);

        if (refreshTokenMapper.rotate(oldHash, next) != 1) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }

        return new IssuedTokens(tokenProvider.issue(member.getMemberId(), member.getTokenVersion()), nextRawToken);
    }

    @Transactional
    public void logout(String rawToken) {
        if (rawToken == null || !rawToken.matches("[A-Za-z0-9_-]{43}")) {
            return;
        }

        String tokenHash = hash(rawToken);
        RefreshToken token = refreshTokenMapper.findByHash(tokenHash);

        if (token == null) {
            return;
        }

        // 만료된 Refresh Token이라도 소유 회원이 확인되므로, 이전에 발급된 Access Token을 모두 무효화한다.
        memberMapper.incrementTokenVersion(token.getMemberId());
        refreshTokenMapper.deleteByHash(tokenHash);
    }

    private RefreshToken createRefreshToken(Long memberId, String rawToken) {
        return RefreshToken.create(memberId, hash(rawToken), clock.instant().plus(properties.refreshTokenTtl()));
    }

    private String newRefreshToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);

        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private void validateTokenFormat(String token) {
        if (token == null || !token.matches("[A-Za-z0-9_-]{43}")) {
            throw new BusinessException(ErrorCode.INVALID_REFRESH_TOKEN);
        }
    }

    private String hash(String token) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256")
                            .digest(token.getBytes(StandardCharsets.UTF_8))
            );
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256을 사용할 수 없습니다", ex);
        }
    }
}
