package com.ssafy.jilpungnodong.dto.chat;

import java.time.Instant;

import com.ssafy.jilpungnodong.entity.ChatMessage;
import com.ssafy.jilpungnodong.entity.MessageRole;
import tools.jackson.databind.JsonNode;

public record ChatMessageResponse(
        Long messageId,
        Long roomId,
        Long replyToMessageId,
        MessageRole messageRole,
        String content,
        JsonNode sources,
        Instant createdAt
) {

    public static ChatMessageResponse from(ChatMessage message, JsonNode sources) {
        return new ChatMessageResponse(
                message.getMessageId(),
                message.getRoomId(),
                message.getReplyToMessageId(),
                message.getMessageRole(),
                message.getContent(),
                sources,
                message.getCreatedAt()
        );
    }
}
