package com.ssafy.jilpungnodong.dto.member;

import jakarta.validation.constraints.NotBlank;

public record DeleteMemberRequest(@NotBlank(message = "비밀번호는 필수입니다") String password) {
}
