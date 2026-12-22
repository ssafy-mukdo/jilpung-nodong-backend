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

    private String nickname;

    private String password;

    private MemberRole memberRole;

    private int tokenVersion;

    public static Member create(String email, String encodedPassword, String nickname) {
        return Member.builder()
                .email(email)
                .nickname(nickname)
                .password(encodedPassword)
                .memberRole(MemberRole.USER)
                .build();
    }
}
