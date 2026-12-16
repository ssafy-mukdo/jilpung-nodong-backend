package com.ssafy.jilpungnodong.dto.chat;

import java.time.Instant;

import com.ssafy.jilpungnodong.entity.ChatRoom;

public record ChatRoomResponse(Long roomId, String title, Instant createdAt, Instant updatedAt) {

    public static ChatRoomResponse from(ChatRoom chatRoom) {
        return new ChatRoomResponse(
                chatRoom.getRoomId(),
                chatRoom.getTitle(),
                chatRoom.getCreatedAt(),
                chatRoom.getUpdatedAt()
        );
    }
}
