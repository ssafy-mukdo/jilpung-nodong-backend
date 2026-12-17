package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsResult;

import java.time.Instant;
import java.util.UUID;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface ChatMetricsMapper {

    int insertRunning(
            @Param("requestId") UUID requestId,
            @Param("userMessageId") Long userMessageId,
            @Param("createdAt") Instant createdAt
    );

    /** RUNNING 인 행만 결과로 갱신한다. 이미 끝난 행이나 없는 행은 건드리지 않고 0 을 돌려준다. */
    int updateResult(@Param("requestId") UUID requestId, @Param("result") ChatMetricsResult result);

    /**
     * 시작 기록이 없을 때 끝난 행을 한 번에 넣는다. 같은 request_id 가 이미 있으면 아무것도 하지 않는다.
     * userMessageId 는 chat_message 에 있을 때만 쓰고, 없으면 NULL 로 넣는다. created_at 은 result 의 접수 시각이다.
     */
    int insertResult(
            @Param("requestId") UUID requestId,
            @Param("userMessageId") Long userMessageId,
            @Param("result") ChatMetricsResult result
    );
}
