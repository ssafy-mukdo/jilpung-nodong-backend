package com.ssafy.jilpungnodong.dto.chat;

import java.time.Instant;

public record ChatMessageCursor(Instant createdAt, long messageId) {
}
