package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.entity.RefreshToken;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface RefreshTokenMapper {

    RefreshToken findByHash(@Param("tokenHash") String tokenHash);

    int upsert(RefreshToken token);

    int rotate(@Param("oldHash") String oldHash, @Param("token") RefreshToken token);

    int deleteByHash(@Param("tokenHash") String tokenHash);
}
