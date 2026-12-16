package com.ssafy.jilpungnodong.dto.member;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateMemberRequest(
        @NotBlank(message = "닉네임은 필수입니다")
        @Size(min = 2, max = 20, message = "닉네임은 2~20자여야 합니다")
        String nickname
) {

    public UpdateMemberRequest {
        if (nickname != null) {
            nickname = nickname.strip();
        }
    }
}
