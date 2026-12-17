package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.mapper.McpChatRoomAccessMapper;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.BadSqlGrammarException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ChatRoomAccessServiceTest {

    private final McpChatRoomAccessMapper mapper = mock(McpChatRoomAccessMapper.class);
    private final ChatRoomAccessService verifier = new ChatRoomAccessService(mapper);

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void captureLogs() {
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(ChatRoomAccessService.class)).addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        ((Logger) LoggerFactory.getLogger(ChatRoomAccessService.class)).detachAppender(logs);
    }

    @Test
    @DisplayName("매퍼가 소유자라고 답하면 true, 아니라고 하면 false 다")
    void delegates() {
        when(mapper.isOwner(1L, 2L)).thenReturn(true);
        when(mapper.isOwner(1L, 3L)).thenReturn(false);

        assertThat(verifier.isOwner(1L, 2L)).isTrue();
        assertThat(verifier.isOwner(1L, 3L)).isFalse();
    }

    @Test
    @DisplayName("테이블이 없는 등 DB 오류는 소유자로 인정하지 않는다(fail closed)")
    void databaseErrorFailsClosed() {
        when(mapper.isOwner(1L, 2L)).thenThrow(
                new BadSqlGrammarException(
                        "select",
                        "SELECT 1",
                        new java.sql.SQLException("relation chat_room does not exist")
                )
        );
        when(mapper.isOwner(1L, 3L)).thenThrow(new DataAccessResourceFailureException("connection refused"));

        assertThat(verifier.isOwner(1L, 2L)).isFalse();
        assertThat(verifier.isOwner(1L, 3L)).isFalse();
    }

    @Test
    @DisplayName("DB 오류로 확인 자체가 실패하면 ERROR 로그로 남기고, 소유자가 아니라는 판정(false)일 때는 로그를 남기지 않는다")
    void checkFailureIsLoggedAsError() {
        when(mapper.isOwner(1L, 2L)).thenThrow(
                new DataAccessResourceFailureException("jdbc:postgresql://db.internal:5432 refused")
        );
        when(mapper.isOwner(1L, 3L)).thenReturn(false);

        assertThat(verifier.isOwner(1L, 3L)).isFalse();
        assertThat(logs.list).isEmpty();

        assertThat(verifier.isOwner(1L, 2L)).isFalse();

        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getFormattedMessage())
                    .contains("소유자 확인 자체가 실패")
                    .contains("roomId=1", "memberId=2")
                    .contains("DataAccessResourceFailureException")
                    // 예외 메시지에 섞일 수 있는 접속 정보는 남기지 않는다.
                    .doesNotContain("db.internal");
        });
    }

    @Test
    @DisplayName("DB 오류가 아닌 예외는 삼키지 않고 그대로 던진다")
    void otherExceptionsPropagate() {
        when(mapper.isOwner(1L, 2L)).thenThrow(new IllegalStateException("버그"));

        assertThatThrownBy(() -> verifier.isOwner(1L, 2L)).isInstanceOf(IllegalStateException.class);
    }
}
