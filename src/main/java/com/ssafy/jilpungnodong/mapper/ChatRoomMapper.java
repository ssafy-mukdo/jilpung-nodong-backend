package com.ssafy.jilpungnodong.mapper;

import java.util.List;

import com.ssafy.jilpungnodong.entity.ChatRoom;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatRoomMapper {

    int insert(ChatRoom chatRoom);

    ChatRoom findById(@Param("roomId") Long roomId);

    ChatRoom findByIdAndMemberId(@Param("roomId") Long roomId, @Param("memberId") Long memberId);

    int updateTitle(
            @Param("roomId") Long roomId,
            @Param("memberId") Long memberId,
            @Param("title") String title
    );

    int deleteByIdAndMemberId(@Param("roomId") Long roomId, @Param("memberId") Long memberId);

    List<ChatRoom> findPageByMemberId(
            @Param("memberId") Long memberId,
            @Param("size") int size,
            @Param("offset") long offset
    );

    long countByMemberId(@Param("memberId") Long memberId);

    int touchByIdAndMemberId(@Param("roomId") Long roomId, @Param("memberId") Long memberId);
}
