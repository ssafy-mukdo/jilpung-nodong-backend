package com.ssafy.jilpungnodong.dto.chat;

import java.util.List;

public record ChatMessageCursorResponse(
        List<ChatMessageResponse> content,
        boolean hasNext,
        String nextCursor
) {
}
