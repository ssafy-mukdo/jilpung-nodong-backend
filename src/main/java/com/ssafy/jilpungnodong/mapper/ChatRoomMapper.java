package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.entity.ChatRoom;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatRoomMapper {

    int insert(ChatRoom chatRoom);

    ChatRoom findById(@Param("roomId") Long roomId);

    List<ChatRoom> findPageByMemberId(
            @Param("memberId") Long memberId,
            @Param("size") int size,
            @Param("offset") long offset
    );

    long countByMemberId(@Param("memberId") Long memberId);
}
