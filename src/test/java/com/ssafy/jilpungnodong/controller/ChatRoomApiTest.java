package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;
import java.util.UUID;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema.sql",
        "spring.datasource.url=${AUTH_TEST_DB_URL}",
        "spring.datasource.username=${AUTH_TEST_DB_USERNAME:jilpung}",
        "spring.datasource.password=${AUTH_TEST_DB_PASSWORD:}",
        "spring.sql.init.schema-locations=classpath:db/schema.sql"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class ChatRoomApiTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MemberMapper members;
    @Autowired JwtTokenProvider tokenProvider;

    private String email;
    private Long memberId;
    private String accessToken;

    @BeforeEach
    void createMember() {
        email = "chat-room-test-" + UUID.randomUUID() + "@example.com";
        Member member = Member.create(email, "test-password-hash");
        members.insert(member);
        memberId = member.getMemberId();
        accessToken = tokenProvider.issue(memberId).accessToken();
    }

    @AfterEach
    void cleanupOwnMember() {
        if (email != null) {
            jdbc.update("DELETE FROM member WHERE email = ?", email);
        }
    }

    @Test
    @DisplayName("인증된 회원의 채팅방을 생성하고 DB 시각 및 회원 연결을 반환한다")
    void createsChatRoom() throws Exception {
        String title = "  점심 메뉴 추천  ";
        MvcResult result = mvc.perform(post("/api/v1/chat-rooms")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("title", title))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.roomId").isNumber())
                .andExpect(jsonPath("$.data.title").value("점심 메뉴 추천"))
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
                .isEqualTo("점심 메뉴 추천");
        assertThat(data.get("createdAt").asString()).isNotBlank();
        assertThat(data.get("updatedAt").asString()).isNotBlank();
    }

    @Test
    @DisplayName("인증이 없으면 채팅방을 생성하지 않는다")
    void requiresAuthentication() throws Exception {
        mvc.perform(post("/api/v1/chat-rooms")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"제목\"}"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_room WHERE member_id = ?", Long.class, memberId))
                .isZero();
    }

    @Test
    @DisplayName("빈 제목과 100자를 넘는 제목은 거절한다")
    void validatesTitle() throws Exception {
        mvc.perform(post("/api/v1/chat-rooms")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"title\":\"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        mvc.perform(post("/api/v1/chat-rooms")
                        .header("Authorization", "Bearer " + accessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of("title", "a".repeat(101)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM chat_room WHERE member_id = ?", Long.class, memberId))
                .isZero();
    }
}
