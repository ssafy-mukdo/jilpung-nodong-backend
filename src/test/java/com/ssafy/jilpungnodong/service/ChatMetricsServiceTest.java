package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsResult;
import com.ssafy.jilpungnodong.entity.MetricsStatus;
import com.ssafy.jilpungnodong.mapper.ChatMetricsMapper;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatMetricsServiceTest {

    private static final long USER_MESSAGE_ID = 42L;
    private static final Instant CREATED_AT = Instant.parse("2001-03-01T00:00:00.123456Z");

    private final ChatMetricsMapper mapper = mock(ChatMetricsMapper.class);
    private final ChatMetricsService service = new ChatMetricsService(mapper);
    private final UUID requestId = UUID.randomUUID();
    private ChatMetricsResult result;

    @BeforeEach
    void setUp() {
        result = new ChatMetricsResult(
                MetricsStatus.SUCCESS, null, null, null, 0, null, null, null, null, null, 5, CREATED_AT, null);
    }

    @Test
    @DisplayName("start 는 접수 시각과 함께 RUNNING 행 삽입을 mapper 에 맡긴다")
    void startDelegatesToMapper() {
        service.start(requestId, USER_MESSAGE_ID, CREATED_AT);

        verify(mapper).insertRunning(requestId, USER_MESSAGE_ID, CREATED_AT);
    }

    @Test
    @DisplayName("start 가 mapper 예외를 만나도 밖으로 던지지 않는다")
    void startSwallowsMapperException() {
        doThrow(new QueryTimeoutException("timeout")).when(mapper).insertRunning(any(), anyLong(), any());

        assertThatCode(() -> service.start(requestId, USER_MESSAGE_ID, CREATED_AT)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("finish 는 갱신된 행이 있으면 새로 넣지 않는다")
    void finishDoesNotInsertWhenUpdated() {
        when(mapper.updateResult(requestId, result)).thenReturn(1);

        service.finish(requestId, USER_MESSAGE_ID, result);

        verify(mapper, never()).insertResult(any(), any(), any());
    }

    @Test
    @DisplayName("finish 는 갱신된 행이 없으면 끝난 행을 새로 넣는다")
    void finishInsertsWhenNothingUpdated() {
        when(mapper.updateResult(requestId, result)).thenReturn(0);

        service.finish(requestId, USER_MESSAGE_ID, result);

        verify(mapper, times(1)).insertResult(requestId, USER_MESSAGE_ID, result);
    }

    @Test
    @DisplayName("삽입이 참조 무결성에 걸리면 user_message_id 를 NULL 로 비워 한 번 더 시도한다")
    void finishRetriesWithNullMessageIdOnIntegrityViolation() {
        when(mapper.updateResult(requestId, result)).thenReturn(0);
        when(mapper.insertResult(eq(requestId), eq(USER_MESSAGE_ID), any()))
                .thenThrow(new DataIntegrityViolationException("fk"));

        assertThatCode(() -> service.finish(requestId, USER_MESSAGE_ID, result)).doesNotThrowAnyException();

        verify(mapper).insertResult(requestId, USER_MESSAGE_ID, result);
        verify(mapper).insertResult(eq(requestId), isNull(), eq(result));
    }

    @Test
    @DisplayName("재시도마저 실패해도 finish 는 예외를 던지지 않는다")
    void finishSwallowsFailureOfRetry() {
        when(mapper.updateResult(requestId, result)).thenReturn(0);
        when(mapper.insertResult(any(), any(), any())).thenThrow(new DataIntegrityViolationException("check"));

        assertThatCode(() -> service.finish(requestId, USER_MESSAGE_ID, result)).doesNotThrowAnyException();

        verify(mapper, times(2)).insertResult(any(), any(), any());
    }

    @Test
    @DisplayName("무결성 위반이 아닌 삽입 실패는 재시도하지 않고 삼킨다")
    void finishDoesNotRetryOtherFailures() {
        when(mapper.updateResult(requestId, result)).thenReturn(0);
        when(mapper.insertResult(any(), any(), any())).thenThrow(new QueryTimeoutException("timeout"));

        assertThatCode(() -> service.finish(requestId, USER_MESSAGE_ID, result)).doesNotThrowAnyException();

        verify(mapper, times(1)).insertResult(any(), any(), any());
    }

    @Test
    @DisplayName("갱신이 예외를 던져도 finish 는 밖으로 던지지 않고 삽입도 시도하지 않는다")
    void finishSwallowsUpdateException() {
        when(mapper.updateResult(requestId, result)).thenThrow(new QueryTimeoutException("timeout"));

        assertThatCode(() -> service.finish(requestId, USER_MESSAGE_ID, result)).doesNotThrowAnyException();

        verify(mapper, never()).insertResult(any(), any(), any());
    }
}
