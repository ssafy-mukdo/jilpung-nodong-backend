package com.ssafy.jilpungnodong.entity;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class ChatMessage {

    private Long messageId;

    private Long roomId;

    private Long replyToMessageId;

    private MessageRole messageRole;

    private String content;

    private String sources;

    private Instant createdAt;

    public static ChatMessage createUser(Long roomId, String content) {
        return ChatMessage.builder()
                .roomId(roomId)
                .messageRole(MessageRole.USER)
                .content(content)
                .sources("[]")
                .build();
    }

    public static ChatMessage createAssistant(Long roomId, Long replyToMessageId, String content, String sources) {
        return ChatMessage.builder()
                .roomId(roomId)
                .replyToMessageId(replyToMessageId)
                .messageRole(MessageRole.ASSISTANT)
                .content(content)
                .sources(sources)
                .build();
    }
}
