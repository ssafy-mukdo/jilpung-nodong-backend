package com.ssafy.jilpungnodong.security;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CurrentMemberConverterTest {

    private final MemberMapper members = mock(MemberMapper.class);
    private final CurrentMemberConverter converter = new CurrentMemberConverter(members);

    @Test
    @DisplayName("토큰의 ver claim이 회원의 토큰 버전과 같으면 인증한다")
    void acceptsMatchingVersion() {
        when(members.findById(1L)).thenReturn(member(2));

        AbstractAuthenticationToken authentication = converter.convert(jwt(2L));

        assertThat(authentication.getPrincipal()).isInstanceOfSatisfying(CurrentMember.class,
                principal -> assertThat(principal.memberId()).isEqualTo(1L));
        assertThat(authentication.getAuthorities()).extracting("authority").containsExactly("ROLE_USER");
    }

    @Test
    @DisplayName("토큰의 ver claim이 회원의 토큰 버전과 다르면 거절한다")
    void rejectsMismatchedVersion() {
        when(members.findById(1L)).thenReturn(member(3));

        assertThatThrownBy(() -> converter.convert(jwt(2L))).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("ver claim이 없는 기존 토큰은 0으로 취급해 회원 버전이 0이면 통과한다")
    void missingClaimIsZeroAndMatchesZero() {
        when(members.findById(1L)).thenReturn(member(0));

        assertThat(converter.convert(jwtWithoutVersion())).isNotNull();
    }

    @Test
    @DisplayName("ver claim이 없는 기존 토큰은 회원 버전이 1 이상이면 거절한다")
    void missingClaimIsRejectedWhenMemberVersionRaised() {
        when(members.findById(1L)).thenReturn(member(1));

        assertThatThrownBy(() -> converter.convert(jwtWithoutVersion())).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("ver claim은 Integer로 읽혀도 같은 숫자로 비교한다")
    void acceptsIntegerClaim() {
        when(members.findById(1L)).thenReturn(member(4));

        assertThat(converter.convert(jwt(4))).isNotNull();
    }

    @Test
    @DisplayName("ver claim이 숫자가 아니면 거절한다")
    void rejectsNonNumericClaim() {
        when(members.findById(1L)).thenReturn(member(0));

        assertThatThrownBy(() -> converter.convert(jwt("0"))).isInstanceOf(BadCredentialsException.class);
    }

    @Test
    @DisplayName("회원이 없으면 거절한다")
    void rejectsMissingMember() {
        when(members.findById(1L)).thenReturn(null);

        assertThatThrownBy(() -> converter.convert(jwt(0L))).isInstanceOf(BadCredentialsException.class);
    }

    private Member member(int tokenVersion) {
        Member member = Member.create("user@example.com", "encoded", "테스트회원");
        ReflectionTestUtils.setField(member, "memberId", 1L);
        ReflectionTestUtils.setField(member, "tokenVersion", tokenVersion);
        return member;
    }

    private Jwt jwt(Object version) {
        return Jwt.withTokenValue("token").header("alg", "HS256").subject("1")
                .claim(JwtTokenProvider.VERSION_CLAIM, version).build();
    }

    private Jwt jwtWithoutVersion() {
        return Jwt.withTokenValue("token").header("alg", "HS256").subject("1").build();
    }
}
