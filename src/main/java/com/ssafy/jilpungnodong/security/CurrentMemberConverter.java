package com.ssafy.jilpungnodong.security;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;

import java.util.List;

import lombok.RequiredArgsConstructor;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class CurrentMemberConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final MemberMapper memberMapper;

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        Long memberId;

        try {
            memberId = Long.valueOf(jwt.getSubject());
        } catch (NumberFormatException ex) {
            throw new BadCredentialsException("잘못된 회원 ID", ex);
        }

        Member member = memberMapper.findById(memberId);

        if (member == null) {
            throw new BadCredentialsException("존재하지 않는 회원");
        }

        if (tokenVersion(jwt) != member.getTokenVersion()) {
            throw new BadCredentialsException("로그아웃되어 무효화된 토큰");
        }

        CurrentMember principal = new CurrentMember(memberId, member.getMemberRole());

        return new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + member.getMemberRole().name()))
        );
    }

    // ver claim이 없는 토큰(버전 도입 전에 발급)은 0으로 취급한다. 숫자가 아닌 값은 일치할 수 없는 값으로 거절한다.
    private long tokenVersion(Jwt jwt) {
        Object claim = jwt.getClaim(JwtTokenProvider.VERSION_CLAIM);

        if (claim == null) {
            return 0L;
        }

        if (claim instanceof Number number) {
            return number.longValue();
        }

        throw new BadCredentialsException("잘못된 토큰 버전");
    }
}
