package com.ssafy.jilpungnodong.mapper;

import java.util.List;

import com.ssafy.jilpungnodong.entity.ChatMessage;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatMessageMapper {

    int insert(ChatMessage message);

    ChatMessage findById(@Param("messageId") Long messageId);

    List<ChatMessage> findPageByRoomId(
            @Param("roomId") Long roomId,
            @Param("size") int size,
            @Param("offset") long offset
    );

    long countByRoomId(@Param("roomId") Long roomId);
}
