package com.ssafy.jilpungnodong.controller;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.UUID;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;
import com.ssafy.jilpungnodong.service.ChatMessageService;
import com.ssafy.jilpungnodong.service.McpChatService;
import com.ssafy.jilpungnodong.service.SourceCollector;
import com.ssafy.jilpungnodong.support.SseTestSupport;
import com.ssafy.jilpungnodong.support.SseTestSupport.SseEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=${AUTH_TEST_DB_URL}",
        "spring.datasource.username=${AUTH_TEST_DB_USERNAME:jilpung}",
        "spring.datasource.password=${AUTH_TEST_DB_PASSWORD:}",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema.sql",
        "app.chat.answer-mode=baseline"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class ChatRoomApiTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MemberMapper members;
    @Autowired JwtTokenProvider tokenProvider;
    @Autowired ChatMessageService chatMessageService;

    // 실제 모델과 MCP 를 부르지 않도록 답변 스트림은 테스트에서 스텁한다.
    @MockitoBean McpChatService mcpChat;

    private String email;
    private Long memberId;
    private String accessToken;
    private String foreignEmail;

    @BeforeEach
    void createMember() {
        email = "chat-room-test-" + UUID.randomUUID() + "@example.com";
        Member member = Member.create(email, "test-password-hash", "테스트회원");
        members.insert(member);
        memberId = member.getMemberId();
        accessToken = tokenProvider.issue(memberId, 0).accessToken();
    }

    @AfterEach
    void cleanupOwnMember() {
        if (email != null) {
            jdbc.update("DELETE FROM member WHERE email = ?", email);
        }
        if (foreignEmail != null) {
            jdbc.update("DELETE FROM member WHERE email = ?", foreignEmail);
        }
    }

    @Test
    @DisplayName("인증된 회원의 채팅방을 생성하고 DB 시각 및 회원 연결을 반환한다")
    void createsChatRoom() throws Exception {
        MvcResult result = mvc.perform(post("/api/v1/chat-rooms")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.roomId").isNumber())
                .andExpect(jsonPath("$.data.title").value("새 상담"))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data.updatedAt").isNotEmpty())
                .andReturn();

        JsonNode data = json.readTree(result.getResponse().getContentAsString()).get("data");
        long roomId = data.get("roomId").asLong();
        assertThat(jdbc.queryForObject(
                "SELECT member_id FROM chat_room WHERE room_id = ?", Long.class, roomId))
                .isEqualTo(memberId);
        assertThat(jdbc.queryForObject(
                "SELECT title FROM chat_room WHERE room_id = ?", String.class, roomId))
                .isEqualTo("새 상담");
        assertThat(data.get("createdAt").asString()).isNotBlank();
        assertThat(data.get("updatedAt").asString()).isNotBlank();
    }

    @Test
    @DisplayName("인증이 없으면 채팅방을 생성하지 않는다")
    void requiresAuthentication() throws Exception {
        mvc.perform(post("/api/v1/chat-rooms"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_room WHERE member_id = ?", Long.class, memberId))
                .isZero();
    }

    @Test
    @DisplayName("생성 요청에 제목을 보내도 기본 제목으로 생성한다")
    void ignoresTitleOnCreate() throws Exception {
        mvc.perform(post("/api/v1/chat-rooms")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"직접 지정한 제목\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.title").value("새 상담"));
    }

    @Test
    @DisplayName("목록은 본인 채팅방만 updatedAt과 roomId 내림차순으로 페이징한다")
    void listsOwnRoomsInStableOrderAndPages() throws Exception {
        Long foreignMemberId = createForeignMember();
        long first = createRoom(memberId, "first");
        long second = createRoom(memberId, "second");
        long third = createRoom(memberId, "third");
        createRoom(foreignMemberId, "foreign");
        jdbc.update("UPDATE chat_room SET updated_at = TIMESTAMPTZ '2026-01-01 00:00:00+00' WHERE member_id = ?", memberId);

        mvc.perform(get("/api/v1/chat-rooms?page=0&size=2")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.totalElements").value(3))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[0].roomId").value(third))
                .andExpect(jsonPath("$.data.content[1].roomId").value(second));

        mvc.perform(get("/api/v1/chat-rooms?page=1&size=2")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].roomId").value(first));
    }

    @Test
    @DisplayName("목록이 비어 있으면 빈 페이지를 반환한다")
    void returnsEmptyPage() throws Exception {
        mvc.perform(get("/api/v1/chat-rooms")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.totalElements").value(0))
                .andExpect(jsonPath("$.data.totalPages").value(0))
                .andExpect(jsonPath("$.data.content.length()").value(0));
    }

    @Test
    @DisplayName("메시지는 최신순 복합 커서로 조회해 동률과 삭제에도 누락 없이 페이지를 이어간다")
    void listsMessagesInStableOrderWithJsonSources() throws Exception {
        long roomId = createRoom(memberId, "메시지 방");
        long first = createUserMessage(roomId, "첫 질문");
        long second = createAssistantMessageWithSources(roomId, first, "첫 답변", "[{\"title\":\"근거\"}]");
        long third = createUserMessage(roomId, "두 번째 질문");
        jdbc.update("UPDATE chat_message SET created_at = TIMESTAMPTZ '2026-01-01 00:00:00+00' WHERE room_id = ?", roomId);

        MvcResult firstPage = mvc.perform(get("/api/v1/chat-rooms/{roomId}/messages", roomId)
                        .param("size", "2")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(true))
                .andExpect(jsonPath("$.data.nextCursor").isNotEmpty())
                .andExpect(jsonPath("$.data.content.length()").value(2))
                .andExpect(jsonPath("$.data.content[0].messageId").value(third))
                .andExpect(jsonPath("$.data.content[1].messageId").value(second))
                .andExpect(jsonPath("$.data.content[1].sources[0].title").value("근거"))
                .andExpect(jsonPath("$.data.content[1].sources").isArray())
                .andExpect(jsonPath("$.data.content[0].sources").isArray())
                .andReturn();
        String cursor = json.readTree(firstPage.getResponse().getContentAsString())
                .get("data").get("nextCursor").asString();
        jdbc.update("DELETE FROM chat_message WHERE message_id = ?", second);
        createUserMessage(roomId, "새 질문");

        mvc.perform(get("/api/v1/chat-rooms/{roomId}/messages", roomId)
                        .param("cursor", cursor)
                        .param("size", "2")
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.nextCursor").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.content.length()").value(1))
                .andExpect(jsonPath("$.data.content[0].messageId").value(first));
    }

    @Test
    @DisplayName("메시지가 없으면 빈 페이지를 반환한다")
    void returnsEmptyMessagePage() throws Exception {
        long roomId = createRoom(memberId, "빈 메시지 방");
        mvc.perform(get("/api/v1/chat-rooms/{roomId}/messages", roomId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasNext").value(false))
                .andExpect(jsonPath("$.data.nextCursor").value(org.hamcrest.Matchers.nullValue()))
                .andExpect(jsonPath("$.data.content.length()").value(0));
    }

    @Test
    @DisplayName("타인 방과 없는 방의 메시지 조회는 403과 404로 구분한다")
    void hidesForeignAndMissingRoomsOnMessageList() throws Exception {
        Long foreignMemberId = createForeignMember();
        long foreignRoomId = createRoom(foreignMemberId, "타인 메시지 방");
        for (long roomId : new long[]{foreignRoomId, Long.MAX_VALUE}) {
            mvc.perform(get("/api/v1/chat-rooms/{roomId}/messages", roomId)
                            .header("Authorization", "Bearer " + accessToken))
                    .andExpect(status().is(roomId == foreignRoomId ? 403 : 404))
                    .andExpect(jsonPath("$.errorCode").value(
                            roomId == foreignRoomId ? "CHAT_ROOM_FORBIDDEN" : "CHAT_ROOM_NOT_FOUND"));
        }
    }

    @Test
    @DisplayName("메시지 목록은 인증이 필요하다")
    void messageListRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/chat-rooms/1/messages"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("메시지 조회는 잘못된 방 ID, 커서, 사이즈를 거절한다")
    void validatesMessageListParameters() throws Exception {
        long roomId = createRoom(memberId, "검증 방");
        for (long invalidRoomId : new long[]{0, -1}) {
            mvc.perform(get("/api/v1/chat-rooms/{roomId}/messages", invalidRoomId)
                            .header("Authorization", "Bearer " + accessToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
        for (String size : new String[]{"0", "101"}) {
            mvc.perform(get("/api/v1/chat-rooms/{roomId}/messages", roomId).param("size", size)
                            .header("Authorization", "Bearer " + accessToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
        String[] invalidCursors = {
            "", "!", cursorToken("not-json"), cursorToken("null"), cursorToken("{}"),
            cursorToken("{\"createdAt\":null,\"messageId\":1}"),
            cursorToken("{\"createdAt\":\"2026-01-01T00:00:00Z\",\"messageId\":0}"),
            cursorToken("{\"createdAt\":\"10000-01-01T00:00:00Z\",\"messageId\":1}")
        };
        for (String cursor : invalidCursors) {
            mvc.perform(get("/api/v1/chat-rooms/{roomId}/messages", roomId).param("cursor", cursor)
                            .header("Authorization", "Bearer " + accessToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
    }

    @Test
    @DisplayName("사용자 질문을 USER 로 저장하고 답변을 스트리밍한 뒤 ASSISTANT 답변과 출처를 저장하고 방 갱신 시각을 수정한다")
    void createsUserMessageAndStreamsAssistantAnswer() throws Exception {
        long roomId = createRoom(memberId, "질문 방");
        jdbc.update("UPDATE chat_room SET updated_at = TIMESTAMPTZ '2020-01-01 00:00:00+00' WHERE room_id = ?", roomId);
        String content = "  점심 메뉴는?\n매운 음식은 빼줘.  ";
        String request = json.writeValueAsString(java.util.Map.of(
                "content", content,
                "messageId", 999,
                "roomId", 999,
                "memberId", 999,
                "messageRole", "ASSISTANT",
                "replyToMessageId", 999,
                "sources", "[{}]"
        ));
        SourceCollector collector = new SourceCollector();
        collector.addAll(List.of(new SourceItem(SourceItem.TYPE_RULING, 3021L, "moel-labor-portal-ruling",
                "ruling-3021", "임금 지급 시기", "질의", "회시", "근로개선정책과-1234", "2019-05-20", 0.9)));
        when(mcpChat.stream(roomId, memberId, content))
                .thenReturn(new AssistantStream(Flux.just("김치찌개를 ", "추천해요."), collector));

        List<SseEvent> events = SseTestSupport.parse(streamBody(roomId, request));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "delta", "done");
        long userMessageId = jdbc.queryForObject(
                "SELECT message_id FROM chat_message WHERE room_id = ? AND message_role = 'USER'", Long.class, roomId);
        long assistantMessageId = jdbc.queryForObject(
                "SELECT message_id FROM chat_message WHERE room_id = ? AND message_role = 'ASSISTANT'", Long.class, roomId);
        JsonNode meta = json.readTree(events.get(0).data());
        assertThat(meta.get("roomId").asLong()).isEqualTo(roomId);
        assertThat(meta.get("userMessageId").asLong()).isEqualTo(userMessageId);
        JsonNode done = json.readTree(events.get(3).data());
        assertThat(done.get("assistantMessageId").asLong()).isEqualTo(assistantMessageId);
        assertThat(done.get("responseType").asString()).isEqualTo("LLM");

        // USER 행은 요청 본문 그대로, 고정 역할로 저장되고 요청 본문의 id, 역할 필드는 무시된다.
        assertThat(jdbc.queryForObject("SELECT reply_to_message_id FROM chat_message WHERE message_id = ?", Long.class, userMessageId))
                .isNull();
        assertThat(jdbc.queryForObject("SELECT content FROM chat_message WHERE message_id = ?", String.class, userMessageId))
                .isEqualTo(content);
        assertThat(jdbc.queryForObject("SELECT sources::text FROM chat_message WHERE message_id = ?", String.class, userMessageId))
                .isEqualTo("[]");

        // ASSISTANT 행은 USER 질문에 연결되고, delta 를 이은 답변과 done 으로 보낸 것과 같은 다섯 필드 출처를 가진다.
        assertThat(jdbc.queryForObject("SELECT reply_to_message_id FROM chat_message WHERE message_id = ?", Long.class, assistantMessageId))
                .isEqualTo(userMessageId);
        assertThat(jdbc.queryForObject("SELECT content FROM chat_message WHERE message_id = ?", String.class, assistantMessageId))
                .isEqualTo("김치찌개를 추천해요.");
        JsonNode storedSources = json.readTree(jdbc.queryForObject(
                "SELECT sources::text FROM chat_message WHERE message_id = ?", String.class, assistantMessageId));
        assertThat(storedSources).isEqualTo(json.readTree("""
                [{"type":"RULING","id":3021,"title":"임금 지급 시기","docNo":"근로개선정책과-1234","answeredAt":"2019-05-20"}]"""));
        assertThat(done.get("sources")).isEqualTo(storedSources);

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ?", Long.class, roomId))
                .isEqualTo(2L);
        assertThat(jdbc.queryForObject("SELECT updated_at FROM chat_room WHERE room_id = ?", java.time.OffsetDateTime.class, roomId))
                .isAfter(java.time.OffsetDateTime.parse("2020-01-01T00:00:00Z"));
    }

    @Test
    @DisplayName("답변 스트림이 실패해도 질문(USER 행)은 남기고 ASSISTANT 행은 만들지 않는다")
    void keepsUserMessageWhenAnswerStreamFails() throws Exception {
        long roomId = createRoom(memberId, "스트림 실패 방");
        when(mcpChat.stream(anyLong(), anyLong(), anyString()))
                .thenReturn(new AssistantStream(
                        Flux.concat(Flux.just("일부 답변"), Flux.error(new IllegalStateException("llm down"))),
                        new SourceCollector()));

        List<SseEvent> events = SseTestSupport.parse(streamBody(roomId, "{\"content\":\"질문\"}"));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "error");
        JsonNode error = json.readTree(events.get(2).data());
        assertThat(error.get("errorCode").asString()).isEqualTo("AI_UNAVAILABLE");
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message WHERE room_id = ? AND message_role = 'USER' AND content = '질문'",
                Long.class, roomId)).isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM chat_message WHERE room_id = ? AND message_role = 'ASSISTANT'", Long.class, roomId))
                .isZero();
    }

    @Test
    @DisplayName("기본 제목인 방의 첫 질문은 제목을 자동 설정하고, 두 번째 질문은 제목을 바꾸지 않는다")
    void assignsTitleFromFirstQuestionOnly() throws Exception {
        long roomId = createRoom(memberId, "새 상담");
        String first = "연차 수당은 어떻게 계산하나요?";
        String second = "퇴직금은 언제 받나요?";
        when(mcpChat.stream(roomId, memberId, first))
                .thenReturn(new AssistantStream(Flux.just("첫 답변"), new SourceCollector()));
        when(mcpChat.stream(roomId, memberId, second))
                .thenReturn(new AssistantStream(Flux.just("둘째 답변"), new SourceCollector()));

        List<SseEvent> firstEvents = SseTestSupport.parse(streamBody(roomId, json.writeValueAsString(java.util.Map.of("content", first))));

        // 테스트에서는 모델 대신 질문을 잘라 쓰는 대체 제목 생성기가 쓰인다(app.chat.room-title.llm-enabled=false).
        // 이 질문은 30자보다 짧아 그대로 제목이 된다. 제목 생성은 응답과 별개로 백그라운드에서 끝난다.
        assertThat(firstEvents).extracting(SseEvent::name).containsExactly("meta", "delta", "done");
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(titleOf(roomId)).isEqualTo(first));

        SseTestSupport.parse(streamBody(roomId, json.writeValueAsString(java.util.Map.of("content", second))));

        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(titleOf(roomId)).isEqualTo(first));
    }

    @Test
    @DisplayName("사용자가 제목을 정한 방의 첫 질문은 제목을 바꾸지 않는다")
    void keepsUserTitleOnFirstQuestion() throws Exception {
        long roomId = createRoom(memberId, "내가 정한 제목");
        String question = "연차 수당은 어떻게 계산하나요?";
        when(mcpChat.stream(roomId, memberId, question))
                .thenReturn(new AssistantStream(Flux.just("답변"), new SourceCollector()));

        SseTestSupport.parse(streamBody(roomId, json.writeValueAsString(java.util.Map.of("content", question))));

        await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(5))
                .untilAsserted(() -> assertThat(titleOf(roomId)).isEqualTo("내가 정한 제목"));
    }

    @Test
    @DisplayName("null, 빈 질문과 2000자를 넘는 질문은 저장하지 않는다")
    void rejectsNullOrBlankUserMessage() throws Exception {
        long roomId = createRoom(memberId, "질문 검증 방");
        for (String request : new String[]{
                "{}", "{\"content\":null}", "{\"content\":\"  \\n\\t\"}",
                "{\"content\":\"" + "가".repeat(2001) + "\"}"}) {
            mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", roomId)
                            .header("Authorization", "Bearer " + accessToken)
                            .accept(MediaType.TEXT_EVENT_STREAM)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(request))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ?", Long.class, roomId))
                .isZero();
        verifyNoInteractions(mcpChat);
    }

    @Test
    @DisplayName("타인 방과 없는 방에는 질문을 저장하지 않는다")
    void hidesForeignAndMissingRoomsOnMessageCreate() throws Exception {
        Long foreignMemberId = createForeignMember();
        long foreignRoomId = createRoom(foreignMemberId, "타인 질문 방");
        String request = "{\"content\":\"질문\"}";
        for (long roomId : new long[]{foreignRoomId, Long.MAX_VALUE}) {
            mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", roomId)
                            .header("Authorization", "Bearer " + accessToken)
                            .accept(MediaType.TEXT_EVENT_STREAM)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(request))
                    .andExpect(status().is(roomId == foreignRoomId ? 403 : 404))
                    .andExpect(jsonPath("$.errorCode").value(
                            roomId == foreignRoomId ? "CHAT_ROOM_FORBIDDEN" : "CHAT_ROOM_NOT_FOUND"));
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ?", Long.class, foreignRoomId))
                .isZero();
        verifyNoInteractions(mcpChat);
    }

    @Test
    @DisplayName("질문 저장은 인증이 필요하다")
    void messageCreateRequiresAuthentication() throws Exception {
        long roomId = createRoom(memberId, "인증 질문 방");
        mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", roomId)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"질문\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ?", Long.class, roomId))
                .isZero();
    }

    @Test
    @DisplayName("0 이하의 방 ID는 질문 저장 요청 오류로 처리한다")
    void rejectsInvalidRoomIdOnMessageCreate() throws Exception {
        for (long roomId : new long[]{0, -1}) {
            mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", roomId)
                            .header("Authorization", "Bearer " + accessToken)
                            .accept(MediaType.TEXT_EVENT_STREAM)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"content\":\"질문\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
    }

    @Test
    @DisplayName("질문 저장 실패 시 방 시각 갱신도 롤백한다")
    void rollsBackRoomTouchWhenMessageInsertFails() throws Exception {
        long roomId = createRoom(memberId, "질문 롤백 방");
        jdbc.update("UPDATE chat_room SET updated_at = TIMESTAMPTZ '2020-01-01 00:00:00+00' WHERE room_id = ?", roomId);
        java.time.OffsetDateTime before = jdbc.queryForObject(
                "SELECT updated_at FROM chat_room WHERE room_id = ?", java.time.OffsetDateTime.class, roomId);

        mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", roomId)
                        .header("Authorization", "Bearer " + accessToken)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of(
                                "content", "invalid" + Character.toString(0) + "content"))))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"));

        assertThat(jdbc.queryForObject("SELECT updated_at FROM chat_room WHERE room_id = ?", java.time.OffsetDateTime.class, roomId))
                .isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ?", Long.class, roomId))
                .isZero();
        verifyNoInteractions(mcpChat);
    }

    @Test
    @DisplayName("내부 Assistant 답변은 USER 질문에만 연결하고 sources 배열을 저장한다")
    void createsAssistantMessageForUserQuestion() throws Exception {
        long roomId = createRoom(memberId, "답변 방");
        long questionId = createUserMessage(roomId, "추천해줘");
        jdbc.update("UPDATE chat_room SET updated_at = TIMESTAMPTZ '2020-01-01 00:00:00+00' WHERE room_id = ?", roomId);
        JsonNode sources = json.readTree("[{\"title\":\"메뉴\",\"url\":\"https://example.com\"}]");

        var response = chatMessageService.createAssistantMessage(memberId, roomId, questionId, "김치찌개를 추천해요.", sources);

        assertThat(response.messageRole().name()).isEqualTo("ASSISTANT");
        assertThat(response.roomId()).isEqualTo(roomId);
        assertThat(response.replyToMessageId()).isEqualTo(questionId);
        assertThat(response.sources().isArray()).isTrue();
        assertThat(jdbc.queryForObject("SELECT message_role FROM chat_message WHERE message_id = ?", String.class,
                response.messageId())).isEqualTo("ASSISTANT");
        assertThat(jdbc.queryForObject("SELECT reply_to_message_id FROM chat_message WHERE message_id = ?", Long.class,
                response.messageId())).isEqualTo(questionId);
        assertThat(jdbc.queryForObject("SELECT sources::text FROM chat_message WHERE message_id = ?", String.class,
                response.messageId())).contains("\"title\": \"메뉴\"");
        assertThat(jdbc.queryForObject("SELECT updated_at FROM chat_room WHERE room_id = ?", java.time.OffsetDateTime.class, roomId))
                .isAfter(java.time.OffsetDateTime.parse("2020-01-01T00:00:00Z"));

        mvc.perform(get("/api/v1/chat-rooms/{roomId}/messages", roomId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content[0].messageRole").value("ASSISTANT"))
                .andExpect(jsonPath("$.data.content[0].replyToMessageId").value(questionId))
                .andExpect(jsonPath("$.data.content[0].sources").isArray())
                .andExpect(jsonPath("$.data.content[0].sources[0].title").value("메뉴"));
    }

    @Test
    @DisplayName("Assistant 저장은 잘못된 ID·본문·출처를 거절한다")
    void validatesAssistantMessageArguments() throws Exception {
        long roomId = createRoom(memberId, "답변 검증 방");
        long questionId = createUserMessage(roomId, "질문");
        JsonNode validSources = json.createArrayNode();

        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, 0, questionId, "답변", validSources),
                ErrorCode.VALIDATION_ERROR);
        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, roomId, 0, "답변", validSources),
                ErrorCode.VALIDATION_ERROR);
        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, roomId, questionId, null, validSources),
                ErrorCode.VALIDATION_ERROR);
        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, roomId, questionId, " \n\t", validSources),
                ErrorCode.VALIDATION_ERROR);
        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, roomId, questionId, "답변", null),
                ErrorCode.VALIDATION_ERROR);
        assertServiceError(() -> chatMessageService.createAssistantMessage(
                memberId, roomId, questionId, "답변", json.createObjectNode()), ErrorCode.VALIDATION_ERROR);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ? AND message_role = 'ASSISTANT'",
                Long.class, roomId)).isZero();
    }

    @Test
    @DisplayName("Assistant 저장은 본인 방과 같은 방의 USER 질문만 허용한다")
    void validatesAssistantReplyTarget() throws Exception {
        long roomId = createRoom(memberId, "답변 대상 방");
        long questionId = createUserMessage(roomId, "내 질문");
        long otherRoomId = createRoom(memberId, "다른 방");
        long otherQuestionId = createUserMessage(otherRoomId, "다른 방 질문");
        long answerId = createAssistantMessageWithSources(roomId, questionId, "이미 존재하는 답변", "[]");
        Long foreignMemberId = createForeignMember();
        long foreignRoomId = createRoom(foreignMemberId, "타인 방");
        long foreignQuestionId = createUserMessage(foreignRoomId, "타인 질문");

        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, roomId, otherQuestionId,
                "답변", json.createArrayNode()), ErrorCode.INVALID_REPLY_MESSAGE);
        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, roomId, Long.MAX_VALUE,
                "답변", json.createArrayNode()), ErrorCode.INVALID_REPLY_MESSAGE);
        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, roomId, answerId,
                "답변", json.createArrayNode()), ErrorCode.INVALID_REPLY_MESSAGE);
        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, roomId, foreignQuestionId,
                "답변", json.createArrayNode()), ErrorCode.INVALID_REPLY_MESSAGE);
        assertServiceError(() -> chatMessageService.createAssistantMessage(memberId, foreignRoomId, foreignQuestionId,
                "답변", json.createArrayNode()), ErrorCode.CHAT_ROOM_FORBIDDEN);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ? AND message_role = 'ASSISTANT'",
                Long.class, roomId)).isEqualTo(1);
    }

    @Test
    @DisplayName("질문당 답변은 하나만 허용하고 중복은 409로 처리한다")
    void rejectsSecondAssistantAnswer() throws Exception {
        long roomId = createRoom(memberId, "중복 답변 방");
        long questionId = createUserMessage(roomId, "질문");
        chatMessageService.createAssistantMessage(memberId, roomId, questionId, "첫 답변", json.createArrayNode());

        assertServiceError(() -> chatMessageService.createAssistantMessage(
                memberId, roomId, questionId, "두 번째 답변", json.createArrayNode()),
                ErrorCode.CHAT_MESSAGE_ALREADY_ANSWERED);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE reply_to_message_id = ?",
                Long.class, questionId)).isEqualTo(1);
    }

    @Test
    @DisplayName("동시에 저장한 Assistant 답변도 질문당 하나만 성공한다")
    void allowsOnlyOneConcurrentAssistantAnswer() throws Exception {
        long roomId = createRoom(memberId, "동시 답변 방");
        long questionId = createUserMessage(roomId, "동시 질문");
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> createAnswerAfter(start, roomId, questionId, "답변 1"));
            var second = executor.submit(() -> createAnswerAfter(start, roomId, questionId, "답변 2"));
            start.countDown();
            ErrorCode firstError = first.get(10, TimeUnit.SECONDS);
            ErrorCode secondError = second.get(10, TimeUnit.SECONDS);

            assertThat(java.util.stream.Stream.of(firstError, secondError).filter(java.util.Objects::isNull).count())
                    .isEqualTo(1);
            assertThat(java.util.stream.Stream.of(firstError, secondError)
                    .filter(error -> error == ErrorCode.CHAT_MESSAGE_ALREADY_ANSWERED).count()).isEqualTo(1);
        } finally {
            executor.shutdownNow();
            assertThat(executor.awaitTermination(5, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE reply_to_message_id = ?",
                Long.class, questionId)).isEqualTo(1);
    }

    @Test
    @DisplayName("Assistant insert 실패 시 방 시각 touch가 롤백된다")
    void rollsBackRoomTouchWhenAssistantInsertFails() throws Exception {
        long roomId = createRoom(memberId, "답변 롤백 방");
        long questionId = createUserMessage(roomId, "질문");
        jdbc.update("UPDATE chat_room SET updated_at = TIMESTAMPTZ '2020-01-01 00:00:00+00' WHERE room_id = ?", roomId);
        java.time.OffsetDateTime before = jdbc.queryForObject(
                "SELECT updated_at FROM chat_room WHERE room_id = ?", java.time.OffsetDateTime.class, roomId);

        assertThatThrownBy(() -> chatMessageService.createAssistantMessage(memberId, roomId, questionId,
                "invalid" + Character.toString(0) + "content", json.createArrayNode())).isInstanceOf(RuntimeException.class);

        assertThat(jdbc.queryForObject("SELECT updated_at FROM chat_room WHERE room_id = ?", java.time.OffsetDateTime.class, roomId))
                .isEqualTo(before);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ? AND message_role = 'ASSISTANT'",
                Long.class, roomId)).isZero();
    }

    @Test
    @DisplayName("페이지·사이즈가 유효하지 않으면 목록 조회를 거절한다")
    void validatesPagination() throws Exception {
        for (String query : new String[]{"page=-1", "size=0", "size=101", "page=9223372036854775807&size=100"}) {
            mvc.perform(get("/api/v1/chat-rooms?" + query)
                            .header("Authorization", "Bearer " + accessToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
    }

    @Test
    @DisplayName("목록 조회도 인증이 필요하다")
    void listRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/chat-rooms"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("회원은 본인 채팅방 상세와 DB 시각을 조회한다")
    void getsOwnChatRoom() throws Exception {
        long roomId = createRoom(memberId, "내 채팅방");

        mvc.perform(get("/api/v1/chat-rooms/{roomId}", roomId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.roomId").value(roomId))
                .andExpect(jsonPath("$.data.title").value("내 채팅방"))
                .andExpect(jsonPath("$.data.createdAt").isNotEmpty())
                .andExpect(jsonPath("$.data.updatedAt").isNotEmpty());
    }

    @Test
    @DisplayName("타인 채팅방과 존재하지 않는 채팅방은 403과 404로 구분한다")
    void hidesForeignAndMissingChatRooms() throws Exception {
        Long foreignMemberId = createForeignMember();
        long foreignRoomId = createRoom(foreignMemberId, "타인 채팅방");

        mvc.perform(get("/api/v1/chat-rooms/{roomId}", foreignRoomId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CHAT_ROOM_FORBIDDEN"));
        mvc.perform(get("/api/v1/chat-rooms/{roomId}", Long.MAX_VALUE)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CHAT_ROOM_NOT_FOUND"));
    }

    @Test
    @DisplayName("상세 조회도 인증이 필요하다")
    void detailRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/chat-rooms/1"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("0 이하의 채팅방 ID는 요청 오류로 처리한다")
    void rejectsInvalidRoomId() throws Exception {
        for (long roomId : new long[]{0, -1}) {
            mvc.perform(get("/api/v1/chat-rooms/{roomId}", roomId)
                            .header("Authorization", "Bearer " + accessToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
    }

    @Test
    @DisplayName("회원은 본인 채팅방 제목을 수정하고 생성 시각은 유지한다")
    void updatesOwnChatRoomTitle() throws Exception {
        long roomId = createRoom(memberId, "기존 제목");
        MvcResult before = mvc.perform(get("/api/v1/chat-rooms/{roomId}", roomId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andReturn();
        String createdAt = json.readTree(before.getResponse().getContentAsString())
                .get("data").get("createdAt").asString();
        jdbc.update("UPDATE chat_room SET updated_at = TIMESTAMPTZ '2020-01-01 00:00:00+00' WHERE room_id = ?", roomId);

        MvcResult result = mvc.perform(patch("/api/v1/chat-rooms/{roomId}", roomId)
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("title", "  새 제목  "))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.title").value("새 제목"))
                .andReturn();
        JsonNode updated = json.readTree(result.getResponse().getContentAsString()).get("data");
        assertThat(updated.get("createdAt").asString()).isEqualTo(createdAt);
        assertThat(Instant.parse(updated.get("updatedAt").asString()))
                .isAfter(Instant.parse("2020-01-01T00:00:00Z"));
        assertThat(jdbc.queryForObject("SELECT title FROM chat_room WHERE room_id = ?", String.class, roomId))
                .isEqualTo("새 제목");
    }

    @Test
    @DisplayName("타인 또는 존재하지 않는 채팅방 제목 수정은 403과 404로 구분한다")
    void hidesForeignAndMissingRoomsOnUpdate() throws Exception {
        Long foreignMemberId = createForeignMember();
        long foreignRoomId = createRoom(foreignMemberId, "타인 제목");
        String request = "{\"title\":\"새 제목\"}";

        mvc.perform(patch("/api/v1/chat-rooms/{roomId}", foreignRoomId)
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CHAT_ROOM_FORBIDDEN"));
        mvc.perform(patch("/api/v1/chat-rooms/{roomId}", Long.MAX_VALUE)
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(request))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CHAT_ROOM_NOT_FOUND"));
        assertThat(jdbc.queryForObject("SELECT title FROM chat_room WHERE room_id = ?", String.class, foreignRoomId))
                .isEqualTo("타인 제목");
    }

    @Test
    @DisplayName("제목 수정도 인증이 필요하다")
    void updateRequiresAuthentication() throws Exception {
        long roomId = createRoom(memberId, "기존 제목");
        mvc.perform(patch("/api/v1/chat-rooms/{roomId}", roomId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"새 제목\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        assertThat(jdbc.queryForObject("SELECT title FROM chat_room WHERE room_id = ?", String.class, roomId))
                .isEqualTo("기존 제목");
    }

    @Test
    @DisplayName("제목 수정은 공백이나 100자를 넘는 제목을 거절한다")
    void validatesUpdatedTitle() throws Exception {
        long roomId = createRoom(memberId, "기존 제목");
        for (String title : new String[]{"", "   ", "a".repeat(101)}) {
            mvc.perform(patch("/api/v1/chat-rooms/{roomId}", roomId)
                            .header("Authorization", "Bearer " + accessToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(java.util.Map.of("title", title))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
        assertThat(jdbc.queryForObject("SELECT title FROM chat_room WHERE room_id = ?", String.class, roomId))
                .isEqualTo("기존 제목");
    }

    @Test
    @DisplayName("0 이하의 채팅방 ID로 제목을 수정하면 요청 오류를 반환한다")
    void rejectsInvalidRoomIdOnUpdate() throws Exception {
        for (long roomId : new long[]{0, -1}) {
            mvc.perform(patch("/api/v1/chat-rooms/{roomId}", roomId)
                            .header("Authorization", "Bearer " + accessToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"title\":\"새 제목\"}"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
    }

    @Test
    @DisplayName("채팅방 삭제는 질문·답변을 cascade 삭제하고 타인 데이터를 보존한다")
    void deletesOwnRoomAndCascadesMessages() throws Exception {
        Long foreignMemberId = createForeignMember();
        long ownRoomId = createRoom(memberId, "삭제할 방");
        long foreignRoomId = createRoom(foreignMemberId, "보존할 방");
        long ownQuestionId = createUserMessage(ownRoomId, "내 질문");
        createAssistantMessage(ownRoomId, ownQuestionId, "내 답변");
        createUserMessage(foreignRoomId, "타인 질문");

        mvc.perform(delete("/api/v1/chat-rooms/{roomId}", ownRoomId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_room WHERE room_id = ?", Long.class, ownRoomId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ?", Long.class, ownRoomId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_room WHERE room_id = ?", Long.class, foreignRoomId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_message WHERE room_id = ?", Long.class, foreignRoomId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("타인 채팅방과 존재하지 않는 채팅방 삭제는 403과 404로 구분한다")
    void hidesForeignAndMissingRoomsOnDelete() throws Exception {
        Long foreignMemberId = createForeignMember();
        long foreignRoomId = createRoom(foreignMemberId, "타인 방");

        mvc.perform(delete("/api/v1/chat-rooms/{roomId}", foreignRoomId)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CHAT_ROOM_FORBIDDEN"));
        mvc.perform(delete("/api/v1/chat-rooms/{roomId}", Long.MAX_VALUE)
                        .header("Authorization", "Bearer " + accessToken))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CHAT_ROOM_NOT_FOUND"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_room WHERE room_id = ?", Long.class, foreignRoomId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("채팅방 삭제도 인증이 필요하다")
    void deleteRequiresAuthentication() throws Exception {
        long roomId = createRoom(memberId, "남아 있어야 하는 방");
        mvc.perform(delete("/api/v1/chat-rooms/{roomId}", roomId))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_room WHERE room_id = ?", Long.class, roomId))
                .isEqualTo(1);
    }

    @Test
    @DisplayName("0 이하의 채팅방 ID 삭제는 요청 오류를 반환한다")
    void rejectsInvalidRoomIdOnDelete() throws Exception {
        for (long roomId : new long[]{0, -1}) {
            mvc.perform(delete("/api/v1/chat-rooms/{roomId}", roomId)
                            .header("Authorization", "Bearer " + accessToken))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
    }

    /** SSE 응답을 끝까지 받아 본문을 돌려준다. 스트림이 끝나야 답변 저장도 끝나므로 DB 확인은 이 호출 뒤에 한다. */
    private String streamBody(long roomId, String body) throws Exception {
        MvcResult started = mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", roomId)
                        .header("Authorization", "Bearer " + accessToken)
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(request().asyncStarted())
                .andReturn();
        started.getAsyncResult(10_000);
        return mvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn()
                .getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private Long createForeignMember() {
        foreignEmail = "chat-room-foreign-" + UUID.randomUUID() + "@example.com";
        Member member = Member.create(foreignEmail, "test-password-hash", "다른회원");
        members.insert(member);
        return member.getMemberId();
    }

    private ErrorCode createAnswerAfter(CountDownLatch start, long roomId, long questionId, String content)
            throws InterruptedException {
        start.await();
        try {
            chatMessageService.createAssistantMessage(memberId, roomId, questionId, content, json.createArrayNode());
            return null;
        } catch (BusinessException exception) {
            return exception.getErrorCode();
        }
    }

    private void assertServiceError(Runnable invocation, ErrorCode expectedErrorCode) {
        assertThatThrownBy(invocation::run)
                .isInstanceOf(BusinessException.class)
                .satisfies(exception -> assertThat(((BusinessException) exception).getErrorCode())
                        .isEqualTo(expectedErrorCode));
    }

    private String titleOf(long roomId) {
        return jdbc.queryForObject("SELECT title FROM chat_room WHERE room_id = ?", String.class, roomId);
    }

    private long createRoom(Long ownerId, String title) {
        return jdbc.queryForObject(
                "INSERT INTO chat_room (member_id, title) VALUES (?, ?) RETURNING room_id",
                Long.class,
                ownerId,
                title
        );
    }

    private long createUserMessage(long roomId, String content) {
        return jdbc.queryForObject(
                "INSERT INTO chat_message (room_id, message_role, content) VALUES (?, 'USER', ?) RETURNING message_id",
                Long.class,
                roomId,
                content
        );
    }

    private void createAssistantMessage(long roomId, long replyToMessageId, String content) {
        createAssistantMessageWithSources(roomId, replyToMessageId, content, "[]");
    }

    private long createAssistantMessageWithSources(long roomId, long replyToMessageId, String content, String sources) {
        return jdbc.queryForObject(
                "INSERT INTO chat_message (room_id, reply_to_message_id, message_role, content, sources) " +
                        "VALUES (?, ?, 'ASSISTANT', ?, ?::jsonb) RETURNING message_id",
                Long.class,
                roomId,
                replyToMessageId,
                content,
                sources
        );
    }

    private String cursorToken(String jsonPayload) {
        return java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(jsonPayload.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
}
