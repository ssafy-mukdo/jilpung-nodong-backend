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

    /** 제목이 아직 기본 제목일 때만 바꾼다. 사용자가 그 사이 바꾼 제목은 덮어쓰지 않는다(0행). */
    int updateTitleIfDefault(
            @Param("roomId") Long roomId,
            @Param("memberId") Long memberId,
            @Param("title") String title,
            @Param("defaultTitle") String defaultTitle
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
