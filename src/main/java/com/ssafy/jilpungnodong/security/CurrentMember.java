package com.ssafy.jilpungnodong.security;

import com.ssafy.jilpungnodong.entity.MemberRole;

public record CurrentMember(Long memberId, MemberRole memberRole) {
}
