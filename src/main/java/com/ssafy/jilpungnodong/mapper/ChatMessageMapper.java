package com.ssafy.jilpungnodong.mapper;

import java.util.List;
import java.time.Instant;

import com.ssafy.jilpungnodong.entity.ChatMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatMessageMapper {

    int insert(ChatMessage message);

    ChatMessage findById(@Param("messageId") Long messageId);

    long countUserMessagesBefore(@Param("roomId") Long roomId, @Param("messageId") Long messageId);

    List<ChatMessage> findBeforeCursorByRoomId(
            @Param("roomId") Long roomId,
            @Param("createdAt") Instant createdAt,
            @Param("messageId") Long messageId,
            @Param("size") int size
    );
}
