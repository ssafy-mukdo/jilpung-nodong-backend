package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.auth.IssuedTokens;
import com.ssafy.jilpungnodong.dto.auth.LoginRequest;
import com.ssafy.jilpungnodong.dto.auth.TokenResponse;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.entity.RefreshToken;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.mapper.RefreshTokenMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtProperties;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AuthServiceTest {
    private final MemberMapper members = mock(MemberMapper.class);
    private final RefreshTokenMapper tokens = mock(RefreshTokenMapper.class);
    private final JwtTokenProvider jwt = mock(JwtTokenProvider.class);
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final Instant now = Instant.parse("2026-12-12T00:00:00Z");
    private AuthService service;

    @BeforeEach
    void setUp() {
        JwtProperties properties = new JwtProperties("test", "test", Duration.ofDays(1),
                Duration.ofDays(7), false, List.of("http://localhost:5173"));
        service = new AuthService(members, tokens, encoder, jwt, properties, Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    @DisplayName("로그인 시 Refresh Token 원문 대신 해시와 만료일을 저장한다")
    void loginStoresOnlyHash() {
        Member member = member();
        when(members.findByEmail("user@example.com")).thenReturn(member);
        when(jwt.issue(1L, 0)).thenReturn(new TokenResponse("jwt", "Bearer", 86400));
        IssuedTokens result = service.login(new LoginRequest("USER@example.com", "password123"));
        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(tokens).upsert(captor.capture());
        assertThat(captor.getValue().getTokenHash()).hasSize(64).isNotEqualTo(result.refreshToken());
        assertThat(captor.getValue().getExpiresAt()).isEqualTo(now.plus(Duration.ofDays(7)));
        assertThat(result.refreshToken()).hasSize(43);
        assertThat(result.toString()).isEqualTo("IssuedTokens[REDACTED]");
    }

    @Test
    @DisplayName("로그인은 회원의 현재 토큰 버전으로 Access Token을 발급한다")
    void loginIssuesWithMemberTokenVersion() {
        Member member = member();
        ReflectionTestUtils.setField(member, "tokenVersion", 3);
        when(members.findByEmail("user@example.com")).thenReturn(member);
        when(jwt.issue(1L, 3)).thenReturn(new TokenResponse("versioned-jwt", "Bearer", 86400));
        IssuedTokens result = service.login(new LoginRequest("user@example.com", "password123"));
        assertThat(result.response().accessToken()).isEqualTo("versioned-jwt");
        verify(jwt).issue(1L, 3);
    }

    @Test
    @DisplayName("없는 이메일과 잘못된 비밀번호는 같은 로그인 오류를 반환한다")
    void invalidCredentials() {
        assertCode(() -> service.login(new LoginRequest("missing@example.com", "password123")),
                ErrorCode.INVALID_CREDENTIALS);
        when(members.findByEmail("user@example.com")).thenReturn(member());
        assertCode(() -> service.login(new LoginRequest("user@example.com", "wrong")),
                ErrorCode.INVALID_CREDENTIALS);
        verifyNoInteractions(tokens, jwt);
    }

    @Test
    @DisplayName("재발급 토큰이 없거나 만료되면 교체하지 않는다")
    void missingOrExpiredRefresh() {
        assertCode(() -> service.refresh(null), ErrorCode.INVALID_REFRESH_TOKEN);
        RefreshToken previous = RefreshToken.create(1L, "test-hash", now);
        when(tokens.findByHash(anyString())).thenReturn(previous);
        assertCode(() -> service.refresh("a".repeat(43)), ErrorCode.INVALID_REFRESH_TOKEN);
        verify(tokens, never()).rotate(anyString(), any());
    }

    @Test
    @DisplayName("조건부 갱신에 실패한 중복 재발급은 토큰을 발급하지 않는다")
    void lostRotationDoesNotIssueAccessToken() {
        when(tokens.findByHash(anyString())).thenReturn(previous());
        when(members.findById(1L)).thenReturn(member());
        when(tokens.rotate(anyString(), any())).thenReturn(0);
        assertCode(() -> service.refresh("a".repeat(43)), ErrorCode.INVALID_REFRESH_TOKEN);
        verifyNoInteractions(jwt);
    }

    @Test
    @DisplayName("재발급이 성공하면 기존 해시를 새 해시로 교체한다")
    void rotatesRefreshToken() {
        when(tokens.findByHash(anyString())).thenReturn(previous());
        when(members.findById(1L)).thenReturn(member());
        when(tokens.rotate(anyString(), any())).thenReturn(1);
        when(jwt.issue(1L, 0)).thenReturn(new TokenResponse("new-jwt", "Bearer", 86400));
        IssuedTokens result = service.refresh("a".repeat(43));
        assertThat(result.response().accessToken()).isEqualTo("new-jwt");
        assertThat(result.refreshToken()).isNotEqualTo("a".repeat(43));
    }

    @Test
    @DisplayName("재발급은 회원의 현재 토큰 버전으로 Access Token을 발급한다")
    void refreshIssuesWithMemberTokenVersion() {
        Member member = member();
        ReflectionTestUtils.setField(member, "tokenVersion", 5);
        when(tokens.findByHash(anyString())).thenReturn(previous());
        when(members.findById(1L)).thenReturn(member);
        when(tokens.rotate(anyString(), any())).thenReturn(1);
        when(jwt.issue(1L, 5)).thenReturn(new TokenResponse("versioned-jwt", "Bearer", 86400));
        IssuedTokens result = service.refresh("a".repeat(43));
        assertThat(result.response().accessToken()).isEqualTo("versioned-jwt");
        verify(jwt).issue(1L, 5);
    }

    @Test
    @DisplayName("재발급 대상 회원이 없으면 교체하지 않는다")
    void refreshRejectsMissingMember() {
        when(tokens.findByHash(anyString())).thenReturn(previous());
        when(members.findById(1L)).thenReturn(null);
        assertCode(() -> service.refresh("a".repeat(43)), ErrorCode.INVALID_REFRESH_TOKEN);
        verify(tokens, never()).rotate(anyString(), any());
        verifyNoInteractions(jwt);
    }

    @Test
    @DisplayName("로그아웃은 토큰 소유 회원의 토큰 버전을 올리고 해시로 토큰을 삭제한다")
    void logoutIncrementsOwnerTokenVersionAndDeletesToken() {
        when(tokens.findByHash(anyString())).thenReturn(RefreshToken.create(9L, "test-hash", now.plusSeconds(60)));
        service.logout("a".repeat(43));
        verify(members).incrementTokenVersion(9L);
        verify(tokens).deleteByHash(argThat(hash -> hash.length() == 64));
        InOrder order = inOrder(tokens, members);
        order.verify(tokens).findByHash(anyString());
        order.verify(members).incrementTokenVersion(9L);
        order.verify(tokens).deleteByHash(anyString());
    }

    @Test
    @DisplayName("만료된 Refresh Token이어도 행이 있으면 로그아웃은 토큰 버전을 올린다")
    void logoutIncrementsTokenVersionForExpiredToken() {
        when(tokens.findByHash(anyString())).thenReturn(RefreshToken.create(9L, "test-hash", now.minusSeconds(60)));
        service.logout("a".repeat(43));
        verify(members).incrementTokenVersion(9L);
        verify(tokens).deleteByHash(anyString());
    }

    @Test
    @DisplayName("로그아웃은 쿠키가 없거나 형식이 틀리거나 토큰이 없으면 조용히 끝나고 토큰 버전을 올리지 않는다")
    void logoutIsIdempotent() {
        service.logout(null);
        service.logout("invalid");
        verifyNoInteractions(tokens, members);
        when(tokens.findByHash(anyString())).thenReturn(null);
        service.logout("a".repeat(43));
        verify(tokens).findByHash(argThat(hash -> hash.length() == 64));
        verify(tokens, never()).deleteByHash(anyString());
        verifyNoInteractions(members);
    }

    private Member member() {
        Member member = Member.create("user@example.com", encoder.encode("password123"), "테스트회원");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        return member;
    }

    private RefreshToken previous() {
        return RefreshToken.create(1L, "test-hash", now.plusSeconds(60));
    }

    private void assertCode(org.assertj.core.api.ThrowableAssert.ThrowingCallable action, ErrorCode code) {
        assertThatThrownBy(action).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.getErrorCode()).isEqualTo(code));
    }
}
