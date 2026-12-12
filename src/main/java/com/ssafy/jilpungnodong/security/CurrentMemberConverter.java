package com.ssafy.jilpungnodong.security;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.mapper.MemberMapper;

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

        CurrentMember principal = new CurrentMember(memberId, member.getMemberRole());

        return new UsernamePasswordAuthenticationToken(
                principal,
                null,
                List.of(new SimpleGrantedAuthority("ROLE_" + member.getMemberRole().name()))
        );
    }
}
