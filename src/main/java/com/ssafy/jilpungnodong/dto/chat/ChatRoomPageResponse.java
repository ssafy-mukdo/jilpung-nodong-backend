package com.ssafy.jilpungnodong.dto.chat;

import java.util.List;

public record ChatRoomPageResponse(
        List<ChatRoomResponse> content,
        long page,
        int size,
        long totalElements,
        long totalPages
) {
}
