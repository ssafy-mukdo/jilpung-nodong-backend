package com.ssafy.jilpungnodong.entity;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class Member extends BaseEntity {

    private Long memberId;

    private String email;

    private String password;

    private MemberRole memberRole;

    public static Member create(String email, String encodedPassword) {
        return Member.builder()
                .email(email)
                .password(encodedPassword)
                .memberRole(MemberRole.USER)
                .build();
    }
}
