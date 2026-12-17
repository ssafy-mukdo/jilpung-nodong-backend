package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsCursor;
import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsCursorResponse;
import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsResponse;
import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsRow;
import com.ssafy.jilpungnodong.dto.metrics.MetricsSummaryResponse;
import com.ssafy.jilpungnodong.entity.MetricsResponseType;
import com.ssafy.jilpungnodong.entity.MetricsStatus;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.ChatMetricsMapper;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 관리자용 지표 조회. 기록용 ChatMetricsService 와 달리 오류를 삼키지 않고 BusinessException 으로 올린다.
 * 400 응답에는 입력값을 싣지 않는다(GlobalExceptionHandler 가 고정 문구만 내린다).
 */
@Service
@RequiredArgsConstructor
public class ChatMetricsQueryService {

    private static final Instant MIN_TIME = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant MAX_TIME = Instant.parse("9999-12-31T23:59:59Z");

    private final ChatMetricsMapper chatMetricsMapper;
    private final ObjectMapper objectMapper;

    @Transactional(readOnly = true)
    public MetricsSummaryResponse summary(String from, String to) {
        Instant fromAt = parseTime(from);
        Instant toAt = parseTime(to);
        validatePeriod(fromAt, toAt);

        return MetricsSummaryResponse.from(chatMetricsMapper.summarize(fromAt, toAt));
    }

    @Transactional(readOnly = true)
    public ChatMetricsCursorResponse list(
            String from,
            String to,
            String status,
            String responseType,
            String cursor,
            int size
    ) {
        if (size < 1 || size > 100 || (cursor != null && cursor.isEmpty())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
        Instant fromAt = parseTime(from);
        Instant toAt = parseTime(to);
        validatePeriod(fromAt, toAt);
        MetricsStatus statusFilter = parseStatus(status);
        MetricsResponseType responseTypeFilter = parseResponseType(responseType);
        ChatMetricsCursor decoded = decodeCursor(cursor);

        List<ChatMetricsRow> rows = chatMetricsMapper.findPage(
                fromAt,
                toAt,
                statusFilter,
                responseTypeFilter,
                decoded == null ? null : decoded.createdAt(),
                decoded == null ? null : decoded.requestId().toString(),
                size + 1);
        boolean hasNext = rows.size() > size;
        if (hasNext) {
            rows = rows.subList(0, size);
        }
        List<ChatMetricsResponse> content = rows
                .stream()
                .map(this::toResponse)
                .toList();
        String nextCursor = hasNext ? encodeCursor(rows.get(rows.size() - 1)) : null;
        return new ChatMetricsCursorResponse(content, hasNext, nextCursor);
    }

    /** 오프셋이 있는 ISO-8601 일시만 받는다. 날짜만 있거나 비어 있거나 범위를 벗어나면 400 이다. */
    private Instant parseTime(String value) {
        if (value == null) {
            return null;
        }
        try {
            Instant time = OffsetDateTime.parse(value).toInstant();
            if (time.isBefore(MIN_TIME) || !time.isBefore(MAX_TIME)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR);
            }
            return time;
        } catch (DateTimeParseException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private void validatePeriod(Instant from, Instant to) {
        if (from != null && to != null && !from.isBefore(to)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    /** 대문자 이름과 정확히 같을 때만 받는다. 빈 값이나 소문자도 400 이다. */
    private MetricsStatus parseStatus(String status) {
        if (status == null) {
            return null;
        }
        try {
            return MetricsStatus.valueOf(status);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private MetricsResponseType parseResponseType(String responseType) {
        if (responseType == null) {
            return null;
        }
        try {
            return MetricsResponseType.valueOf(responseType);
        } catch (IllegalArgumentException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private ChatMetricsCursor decodeCursor(String cursor) {
        if (cursor == null) {
            return null;
        }
        try {
            if (cursor.length() > 1024) {
                throw new IllegalArgumentException("Cursor is too long");
            }
            byte[] decoded = Base64.getUrlDecoder().decode(cursor);
            ChatMetricsCursor value = objectMapper.readValue(decoded, ChatMetricsCursor.class);
            if (value == null || value.createdAt() == null || value.requestId() == null
                    || value.createdAt().isBefore(MIN_TIME)
                    || !value.createdAt().isBefore(MAX_TIME)) {
                throw new IllegalArgumentException("Invalid cursor fields");
            }
            return value;
        } catch (RuntimeException exception) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR);
        }
    }

    private String encodeCursor(ChatMetricsRow row) {
        try {
            byte[] encoded = objectMapper.writeValueAsBytes(
                    new ChatMetricsCursor(row.getCreatedAt(), UUID.fromString(row.getRequestId())));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(encoded);
        } catch (JacksonException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
    }

    private ChatMetricsResponse toResponse(ChatMetricsRow row) {
        try {
            JsonNode modelUsage = row.getModelUsage() == null ? null : objectMapper.readTree(row.getModelUsage());
            return ChatMetricsResponse.from(row, modelUsage);
        } catch (JacksonException exception) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR);
        }
    }
}
