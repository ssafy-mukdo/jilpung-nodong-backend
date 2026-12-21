package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.entity.Member;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface MemberMapper {

    Member findByEmail(@Param("email") String email);

    Member findById(@Param("memberId") Long memberId);

    int insert(Member member);

    int deleteById(@Param("memberId") Long memberId);

    int updateNickname(@Param("memberId") Long memberId, @Param("nickname") String nickname);

    int incrementTokenVersion(@Param("memberId") Long memberId);
}
