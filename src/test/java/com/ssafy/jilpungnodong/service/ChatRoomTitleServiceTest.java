package com.ssafy.jilpungnodong.service;

import java.util.List;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.ssafy.jilpungnodong.entity.ChatRoom;
import com.ssafy.jilpungnodong.mapper.ChatMessageMapper;
import com.ssafy.jilpungnodong.mapper.ChatRoomMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 첫 질문 판단, 조건부 저장, 실패 삼키기를 모델 없이 동기로 확인한다. */
class ChatRoomTitleServiceTest {

    private static final long MEMBER_ID = 7L;
    private static final long ROOM_ID = 1L;
    private static final long USER_MESSAGE_ID = 10L;
    private static final String QUESTION = "연차 수당은 어떻게 계산하나요?";
    private static final String DEFAULT_TITLE = ChatRoomService.DEFAULT_TITLE;

    private final ChatRoomMapper chatRooms = mock(ChatRoomMapper.class);
    private final ChatMessageMapper chatMessages = mock(ChatMessageMapper.class);
    private final ChatRoomTitleGenerator generator = mock(ChatRoomTitleGenerator.class);
    private final ChatRoomTitleService service = new ChatRoomTitleService(chatRooms, chatMessages, generator);

    private final Logger logger = (Logger) LoggerFactory.getLogger(ChatRoomTitleService.class);
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void attach() {
        logs = new ListAppender<>();
        logs.start();
        logger.addAppender(logs);
        when(chatMessages.countUserMessagesBefore(ROOM_ID, USER_MESSAGE_ID)).thenReturn(0L);
        when(chatRooms.findByIdAndMemberId(ROOM_ID, MEMBER_ID)).thenReturn(ChatRoom.create(MEMBER_ID, DEFAULT_TITLE));
        when(chatRooms.updateTitleIfDefault(anyLong(), anyLong(), anyString(), anyString())).thenReturn(1);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(logs);
    }

    @Test
    @DisplayName("첫 질문이고 제목이 기본 제목이면 만든 제목을 조건부 UPDATE 로 저장한다")
    void savesGeneratedTitleForFirstQuestion() {
        when(generator.generate(QUESTION)).thenReturn("연차 수당 계산 방법");

        boolean assigned = service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION);

        assertThat(assigned).isTrue();
        verify(chatRooms).updateTitleIfDefault(ROOM_ID, MEMBER_ID, "연차 수당 계산 방법", DEFAULT_TITLE);
    }

    @Test
    @DisplayName("먼저 만들어진 사용자 메시지가 있으면(두 번째 이후 질문) 모델도 부르지 않고 저장하지도 않는다")
    void skipsWhenNotFirstQuestion() {
        when(chatMessages.countUserMessagesBefore(ROOM_ID, USER_MESSAGE_ID)).thenReturn(1L);

        boolean assigned = service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION);

        assertThat(assigned).isFalse();
        verifyNoInteractions(generator);
        verify(chatRooms, never()).updateTitleIfDefault(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("사용자가 이미 제목을 바꾼 방은 모델을 부르지 않는다")
    void skipsWhenTitleAlreadyChanged() {
        when(chatRooms.findByIdAndMemberId(ROOM_ID, MEMBER_ID)).thenReturn(ChatRoom.create(MEMBER_ID, "내가 정한 제목"));

        boolean assigned = service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION);

        assertThat(assigned).isFalse();
        verifyNoInteractions(generator);
        verify(chatRooms, never()).updateTitleIfDefault(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    @DisplayName("방이 없거나 내 방이 아니면 아무것도 하지 않는다")
    void skipsWhenRoomNotOwned() {
        when(chatRooms.findByIdAndMemberId(ROOM_ID, MEMBER_ID)).thenReturn(null);

        assertThat(service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION)).isFalse();
        verifyNoInteractions(generator);
    }

    @Test
    @DisplayName("모델을 부르는 사이 사용자가 제목을 바꿔 UPDATE 가 0행이면 덮어쓰지 않고 false 이다")
    void doesNotOverwriteTitleChangedDuringGeneration() {
        when(generator.generate(QUESTION)).thenReturn("자동 제목");
        when(chatRooms.updateTitleIfDefault(ROOM_ID, MEMBER_ID, "자동 제목", DEFAULT_TITLE)).thenReturn(0);

        assertThat(service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION)).isFalse();
    }

    @Test
    @DisplayName("생성기가 빈 제목을 돌려주면 질문을 잘라 만든 대체 제목을 저장한다")
    void usesFallbackWhenGeneratorReturnsBlank() {
        when(generator.generate(QUESTION)).thenReturn("  ");

        service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION);

        verify(chatRooms).updateTitleIfDefault(ROOM_ID, MEMBER_ID, ChatRoomTitles.fallback(QUESTION), DEFAULT_TITLE);
    }

    @Test
    @DisplayName("생성기가 100자를 넘는 제목을 돌려줘도 100자로 잘라 저장한다")
    void cutsOverlongTitle() {
        when(generator.generate(QUESTION)).thenReturn("가".repeat(150));

        service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION);

        verify(chatRooms).updateTitleIfDefault(
                ROOM_ID, MEMBER_ID, "가".repeat(ChatRoomService.MAX_TITLE_LENGTH), DEFAULT_TITLE);
    }

    @Test
    @DisplayName("생성기가 예외를 던져도 밖으로 던지지 않고 WARN 한 줄만 남긴다(질문 원문과 스택 없이)")
    void swallowsGeneratorFailure() {
        when(generator.generate(QUESTION)).thenThrow(new IllegalStateException("model down: " + QUESTION));

        boolean assigned = service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION);

        assertThat(assigned).isFalse();
        verify(chatRooms, never()).updateTitleIfDefault(anyLong(), anyLong(), anyString(), anyString());
        List<ILoggingEvent> warnings = logs.list.stream()
                .filter(event -> event.getLevel().isGreaterOrEqual(Level.WARN)).toList();
        assertThat(warnings).hasSize(1);
        assertThat(warnings.get(0).getFormattedMessage())
                .contains("IllegalStateException").doesNotContain("연차").doesNotContain("model down");
        assertThat(warnings.get(0).getThrowableProxy()).isNull();
    }

    @Test
    @DisplayName("DB 조회나 저장이 실패해도 밖으로 던지지 않는다")
    void swallowsMapperFailure() {
        when(chatMessages.countUserMessagesBefore(ROOM_ID, USER_MESSAGE_ID))
                .thenThrow(new org.springframework.dao.DataAccessResourceFailureException("db down"));

        assertThat(service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, USER_MESSAGE_ID, QUESTION)).isFalse();
        verifyNoInteractions(generator);
    }

    @Test
    @DisplayName("질문 메시지 식별자를 모르면 첫 질문인지 알 수 없어 아무것도 하지 않는다")
    void skipsWithoutMessageId() {
        assertThat(service.assignIfFirstQuestion(MEMBER_ID, ROOM_ID, null, QUESTION)).isFalse();
        verifyNoInteractions(generator, chatMessages);
        verify(chatRooms, never()).updateTitleIfDefault(any(), any(), any(), any());
    }
}
