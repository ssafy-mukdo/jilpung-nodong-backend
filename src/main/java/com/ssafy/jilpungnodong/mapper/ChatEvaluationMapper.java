package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.entity.ChatEvaluation;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatEvaluationMapper {

    int insert(ChatEvaluation evaluation);

    Optional<ChatEvaluation> findByIdAndMemberId(
            @Param("evaluationId") UUID evaluationId,
            @Param("memberId") long memberId
    );

    List<ChatEvaluation> findByMemberId(
            @Param("memberId") long memberId,
            @Param("cursorCreatedAt") Instant cursorCreatedAt,
            @Param("cursorEvaluationId") UUID cursorEvaluationId,
            @Param("limit") int limit
    );
}
