package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsResult;
import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsRow;
import com.ssafy.jilpungnodong.dto.metrics.MetricsSummaryRow;
import com.ssafy.jilpungnodong.entity.MetricsResponseType;
import com.ssafy.jilpungnodong.entity.MetricsStatus;

import java.time.Instant;
import java.util.List;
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

    /** from 이상 to 미만인 행을 집계한다. 둘 다 null 이면 전체이고, 행이 없어도 한 줄을 돌려준다. */
    MetricsSummaryRow summarize(@Param("from") Instant from, @Param("to") Instant to);

    /**
     * 최신순(created_at, request_id 내림차순)으로 limit 건을 읽는다. null 인 조건은 걸지 않는다.
     * 커서는 직전 쪽 마지막 행의 값이며, 둘 다 있을 때만 그 뒤쪽 행부터 읽는다.
     * cursorRequestId 는 UUID 정규형 문자열이어야 한다.
     */
    List<ChatMetricsRow> findPage(
            @Param("from") Instant from,
            @Param("to") Instant to,
            @Param("status") MetricsStatus status,
            @Param("responseType") MetricsResponseType responseType,
            @Param("cursorCreatedAt") Instant cursorCreatedAt,
            @Param("cursorRequestId") String cursorRequestId,
            @Param("limit") int limit
    );
}
