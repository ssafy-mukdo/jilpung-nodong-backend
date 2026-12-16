package com.ssafy.jilpungnodong.dto.chat;

import jakarta.validation.constraints.NotNull;

public record UpdateChatRoomRequest(
        @NotNull(message = "채팅방 제목은 필수입니다")
        String title
) {
}
