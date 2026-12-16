package com.ssafy.jilpungnodong.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

/** MCP 도구의 채팅방 소유자 확인 전용 매퍼. feat/chat 병합 뒤 ChatRoomMapper 로 대체한다. */
@Mapper
public interface McpChatRoomAccessMapper {

    /** room_id 방의 member_id 가 소유자면 true. */
    boolean isOwner(@Param("roomId") long roomId, @Param("memberId") long memberId);
}
