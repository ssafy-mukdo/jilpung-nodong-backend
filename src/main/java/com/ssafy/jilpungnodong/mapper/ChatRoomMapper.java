package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.entity.ChatRoom;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatRoomMapper {

    int insert(ChatRoom chatRoom);

    ChatRoom findById(@Param("roomId") Long roomId);
}
