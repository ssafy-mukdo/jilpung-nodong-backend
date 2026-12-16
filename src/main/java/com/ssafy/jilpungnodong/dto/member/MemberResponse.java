package com.ssafy.jilpungnodong.dto.member;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.entity.MemberRole;

public record MemberResponse(Long memberId, String email, String nickname, MemberRole memberRole) {

    public static MemberResponse from(Member member) {
        return new MemberResponse(
                member.getMemberId(),
                member.getEmail(),
                member.getNickname(),
                member.getMemberRole()
        );
    }
}
