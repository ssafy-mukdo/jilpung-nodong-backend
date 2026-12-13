package com.ssafy.jilpungnodong.dto.chat;

import java.util.List;

public record ChatMessagePageResponse(
        List<ChatMessageResponse> content,
        long page,
        int size,
        long totalElements,
        long totalPages
) {
}
