package com.ssafy.jilpungnodong.mapper;

import java.time.OffsetDateTime;
import java.util.UUID;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.service.McpChatService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;

/** 방 제목 자동 생성에 쓰는 두 쿼리를 실제 Postgres 에서 확인한다. */
@SpringBootTest(properties = {
        "spring.datasource.url=${AUTH_TEST_DB_URL}",
        "spring.datasource.username=${AUTH_TEST_DB_USERNAME:jilpung}",
        "spring.datasource.password=${AUTH_TEST_DB_PASSWORD:}",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema.sql"
})
@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class ChatRoomTitleMapperTest {

    private static final String DEFAULT_TITLE = "새 상담";

    @Autowired ChatRoomMapper chatRooms;
    @Autowired ChatMessageMapper chatMessages;
    @Autowired MemberMapper members;
    @Autowired JdbcTemplate jdbc;

    // 실제 모델과 MCP 를 부르지 않도록 채팅 서비스는 목으로 둔다.
    @MockitoBean McpChatService mcpChat;

    private String email;
    private String foreignEmail;
    private Long memberId;
    private Long foreignMemberId;

    @BeforeEach
    void createMembers() {
        email = "chat-title-mapper-" + UUID.randomUUID() + "@example.com";
        Member member = Member.create(email, "test-password-hash", "제목회원");
        members.insert(member);
        memberId = member.getMemberId();

        foreignEmail = "chat-title-foreign-" + UUID.randomUUID() + "@example.com";
        Member foreign = Member.create(foreignEmail, "test-password-hash", "다른회원");
        members.insert(foreign);
        foreignMemberId = foreign.getMemberId();
    }

    @AfterEach
    void cleanup() {
        // 채팅방과 메시지는 회원 삭제로 함께 지워진다(ON DELETE CASCADE).
        jdbc.update("DELETE FROM member WHERE email IN (?, ?)", email, foreignEmail);
    }

    @Test
    @DisplayName("기본 제목인 방은 새 제목으로 바뀌고 정렬 기준 updated_at 은 그대로다")
    void updatesDefaultTitleWithoutTouchingUpdatedAt() {
        long roomId = createRoom(memberId, DEFAULT_TITLE);
        jdbc.update("UPDATE chat_room SET updated_at = TIMESTAMPTZ '2020-01-01 00:00:00+00' WHERE room_id = ?", roomId);

        int updated = chatRooms.updateTitleIfDefault(roomId, memberId, "연차 수당 계산", DEFAULT_TITLE);

        assertThat(updated).isEqualTo(1);
        assertThat(titleOf(roomId)).isEqualTo("연차 수당 계산");
        assertThat(jdbc.queryForObject("SELECT updated_at FROM chat_room WHERE room_id = ?", OffsetDateTime.class, roomId))
                .isEqualTo(OffsetDateTime.parse("2020-01-01T00:00:00Z"));
    }

    @Test
    @DisplayName("사용자가 제목을 바꾼 방은 0행이 바뀌고 제목이 그대로다")
    void doesNotOverwriteUserTitle() {
        long roomId = createRoom(memberId, "내가 정한 제목");

        int updated = chatRooms.updateTitleIfDefault(roomId, memberId, "자동 제목", DEFAULT_TITLE);

        assertThat(updated).isZero();
        assertThat(titleOf(roomId)).isEqualTo("내가 정한 제목");
    }

    @Test
    @DisplayName("한 번 자동 제목이 붙은 방에는 다시 적용되지 않는다")
    void doesNotApplyTwice() {
        long roomId = createRoom(memberId, DEFAULT_TITLE);

        assertThat(chatRooms.updateTitleIfDefault(roomId, memberId, "첫 제목", DEFAULT_TITLE)).isEqualTo(1);
        assertThat(chatRooms.updateTitleIfDefault(roomId, memberId, "둘째 제목", DEFAULT_TITLE)).isZero();
        assertThat(titleOf(roomId)).isEqualTo("첫 제목");
    }

    @Test
    @DisplayName("다른 회원의 방은 기본 제목이어도 바꾸지 않는다")
    void doesNotUpdateOtherMembersRoom() {
        long roomId = createRoom(foreignMemberId, DEFAULT_TITLE);

        int updated = chatRooms.updateTitleIfDefault(roomId, memberId, "남의 방 제목", DEFAULT_TITLE);

        assertThat(updated).isZero();
        assertThat(titleOf(roomId)).isEqualTo(DEFAULT_TITLE);
    }

    @Test
    @DisplayName("countUserMessagesBefore 는 같은 방의 더 작은 id 의 USER 메시지만 센다")
    void countsOnlyEarlierUserMessagesInSameRoom() {
        long roomId = createRoom(memberId, DEFAULT_TITLE);
        long otherRoomId = createRoom(memberId, DEFAULT_TITLE);
        long otherRoomMessage = createMessage(otherRoomId, "USER", "다른 방 질문");
        long first = createMessage(roomId, "USER", "첫 질문");
        long answer = createAnswer(roomId, first, "답변");
        long second = createMessage(roomId, "USER", "두 번째 질문");

        assertThat(chatMessages.countUserMessagesBefore(roomId, first)).isZero();
        assertThat(chatMessages.countUserMessagesBefore(roomId, answer)).isEqualTo(1L);
        assertThat(chatMessages.countUserMessagesBefore(roomId, second)).isEqualTo(1L);
        assertThat(chatMessages.countUserMessagesBefore(otherRoomId, otherRoomMessage)).isZero();
    }

    private long createRoom(Long ownerId, String title) {
        return jdbc.queryForObject(
                "INSERT INTO chat_room (member_id, title) VALUES (?, ?) RETURNING room_id", Long.class, ownerId, title);
    }

    private long createMessage(long roomId, String role, String content) {
        return jdbc.queryForObject(
                "INSERT INTO chat_message (room_id, message_role, content) VALUES (?, ?, ?) RETURNING message_id",
                Long.class, roomId, role, content);
    }

    private long createAnswer(long roomId, long replyTo, String content) {
        return jdbc.queryForObject(
                "INSERT INTO chat_message (room_id, reply_to_message_id, message_role, content) "
                        + "VALUES (?, ?, 'ASSISTANT', ?) RETURNING message_id",
                Long.class, roomId, replyTo, content);
    }

    private String titleOf(long roomId) {
        return jdbc.queryForObject("SELECT title FROM chat_room WHERE room_id = ?", String.class, roomId);
    }
}
