package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.mapper.RefreshTokenMapper;
import com.ssafy.jilpungnodong.entity.RefreshToken;
import com.ssafy.jilpungnodong.security.jwt.JwtProperties;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;
import com.ssafy.jilpungnodong.service.AuthService;
import jakarta.servlet.http.Cookie;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
        "spring.datasource.url=${AUTH_TEST_DB_URL}",
        "spring.datasource.username=${AUTH_TEST_DB_USERNAME:auth_test}",
        "spring.datasource.password=${AUTH_TEST_DB_PASSWORD:}",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema.sql"
})
@AutoConfigureMockMvc
@Import(AuthApiTest.AdminProbe.class)
@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class AuthApiTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired PasswordEncoder passwordEncoder;
    @Autowired JwtEncoder encoder;
    @Autowired JwtProperties properties;
    @Autowired JwtTokenProvider provider;
    @Autowired MemberMapper members;
    @Autowired RefreshTokenMapper refreshTokens;
    @Autowired AuthService authService;
    private final List<String> emails = new ArrayList<>();

    @Test
    @DisplayName("닉네임은 필수이며 공백 제거 후 2~20자를 검증한다")
    void validatesNickname() throws Exception {
        for (String nickname : new String[]{"", " ", "가", "가".repeat(21)}) {
            mvc.perform(post("/api/v1/members")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(java.util.Map.of(
                                    "email", "invalid-nickname@example.com",
                                    "password", "password123", "nickname", nickname))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.nickname").isNotEmpty());
        }
        mvc.perform(post("/api/v1/members")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"missing-nickname@example.com\",\"password\":\"password123\"}"))
                .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.nickname").isNotEmpty());
    }

    @Test
    @DisplayName("닉네임은 공백을 제거해 저장하며 중복을 허용한다")
    void normalizesAndAllowsDuplicateNicknames() throws Exception {
        for (String nickname : new String[]{"  같은닉네임  ", "같은닉네임", "가나", "  " + "가".repeat(20) + "  "}) {
            String email = "nickname-" + UUID.randomUUID() + "@example.com";
            emails.add(email);
            mvc.perform(post("/api/v1/members")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(java.util.Map.of(
                                    "email", email, "password", "password123", "nickname", nickname))))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.data.nickname").value(nickname.strip()))
                    .andExpect(jsonPath("$.data.createdAt").doesNotExist())
                    .andExpect(jsonPath("$.data.password").doesNotExist());
            assertThat(members.findByEmail(email).getNickname()).isEqualTo(nickname.strip());
            assertThat(members.findByEmail(email).getCreatedAt()).isNotNull();
        }
    }

    @Test
    @DisplayName("닉네임만 변경하고 다른 회원 및 계정 필드는 보존한다")
    void updatesOnlyOwnNickname() throws Exception {
        String email = register();
        String otherEmail = register();
        var before = members.findByEmail(email);
        String token = access(login(email));
        jdbc.update("UPDATE member SET updated_at = TIMESTAMPTZ '2020-01-01 00:00:00+00' WHERE member_id = ?",
                before.getMemberId());

        for (String nickname : new String[]{"가나", "  " + "가".repeat(20) + "  ", "테스트회원", "테스트회원"}) {
            mvc.perform(patch("/api/v1/members/me")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(java.util.Map.of(
                                    "nickname", nickname, "email", otherEmail,
                                    "password", "hacked-password", "memberRole", "ADMIN"))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.nickname").value(nickname.strip()))
                    .andExpect(jsonPath("$.data.email").value(email))
                    .andExpect(jsonPath("$.data.memberRole").value("USER"))
                    .andExpect(jsonPath("$.data.createdAt").doesNotExist())
                    .andExpect(jsonPath("$.data.password").doesNotExist());
        }
        var after = members.findByEmail(email);
        assertThat(after.getPassword()).isEqualTo(before.getPassword());
        assertThat(after.getCreatedAt()).isEqualTo(before.getCreatedAt());
        assertThat(after.getUpdatedAt()).isAfter(java.time.Instant.parse("2020-01-01T00:00:00Z"));
        assertThat(members.findByEmail(otherEmail).getNickname()).isEqualTo("테스트회원");
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.nickname").value("테스트회원"));
    }

    @Test
    @DisplayName("닉네임 변경의 입력 오류와 미인증 요청을 거절한다")
    void rejectsInvalidNicknameUpdates() throws Exception {
        String email = register();
        String token = access(login(email));
        for (String nickname : new String[]{"", " ", "가", "가".repeat(21)}) {
            mvc.perform(patch("/api/v1/members/me")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(java.util.Map.of("nickname", nickname))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.nickname").isNotEmpty());
        }
        for (String body : new String[]{"{}", "{\"nickname\":null}"}) {
            mvc.perform(patch("/api/v1/members/me")
                            .header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.nickname").isNotEmpty());
        }
        mvc.perform(patch("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
        mvc.perform(patch("/api/v1/members/me").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"nickname\":\"변경닉네임\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/v1/members/me").header("Authorization", "Bearer invalid")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"변경닉네임\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(members.findByEmail(email).getNickname()).isEqualTo("테스트회원");
    }

    @Test
    @DisplayName("삭제된 회원의 유효 JWT는 조회·수정 모두 인증 단계에서 거절한다")
    void rejectsDeletedMemberBeforeService() throws Exception {
        String email = register();
        String token = access(login(email));
        jdbc.update("DELETE FROM member WHERE email = ?", email);

        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/v1/members/me").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"변경닉네임\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("탈퇴는 본인 데이터만 연쇄 삭제하고 쿠키를 만료시키며 기존 토큰을 거절한다")
    void withdrawsOwnMemberAndDependentData() throws Exception {
        String email = register();
        String otherEmail = register();
        long memberId = members.findByEmail(email).getMemberId();
        long otherId = members.findByEmail(otherEmail).getMemberId();
        MvcResult loginResult = login(email);
        String token = access(loginResult);
        login(otherEmail);
        long roomId = jdbc.queryForObject(
                "INSERT INTO chat_room(member_id,title) VALUES (?, '탈퇴방') RETURNING room_id", Long.class, memberId);
        long questionId = jdbc.queryForObject(
                "INSERT INTO chat_message(room_id,message_role,content) VALUES (?, 'USER', '질문') RETURNING message_id",
                Long.class, roomId);
        jdbc.update("INSERT INTO chat_message(room_id,reply_to_message_id,message_role,content) "
                + "VALUES (?, ?, 'ASSISTANT', '답변')", roomId, questionId);
        long otherRoom = jdbc.queryForObject(
                "INSERT INTO chat_room(member_id,title) VALUES (?, '다른방') RETURNING room_id", Long.class, otherId);
        jdbc.update("INSERT INTO chat_message(room_id,message_role,content) VALUES (?, 'USER', '다른질문')", otherRoom);

        MvcResult deleted = mvc.perform(delete("/api/v1/members/me")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(java.util.Map.of(
                                "password", "password123", "memberId", otherId))))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Max-Age=0")))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("HttpOnly")))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("SameSite=Lax")))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.containsString("Path=/api/v1/auth")))
                .andReturn();
        assertThat(deleted.getResponse().getHeader("Set-Cookie").contains("Secure"))
                .isEqualTo(properties.cookieSecure());
        assertThat(members.findById(memberId)).isNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token WHERE member_id=?", Long.class, memberId))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_room WHERE room_id=?", Long.class, roomId)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_message WHERE room_id=?", Long.class, roomId)).isZero();
        assertThat(members.findById(otherId)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token WHERE member_id=?", Long.class, otherId))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_message WHERE room_id=?", Long.class, otherRoom))
                .isEqualTo(1);
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/v1/members/me").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"nickname\":\"변경닉네임\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/members/me").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/auth/refresh").cookie(refreshCookie(loginResult))
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("탈퇴 입력과 비밀번호 오류는 회원·토큰·쿠키를 변경하지 않는다")
    void rejectsInvalidWithdrawalWithoutChangingData() throws Exception {
        String email = register();
        long id = members.findByEmail(email).getMemberId();
        String token = access(login(email));
        long room = jdbc.queryForObject(
                "INSERT INTO chat_room(member_id,title) VALUES (?, '보존방') RETURNING room_id", Long.class, id);
        for (String password : new String[]{"wrong-password", "가".repeat(25)}) {
            mvc.perform(delete("/api/v1/members/me").header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsString(java.util.Map.of("password", password))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("PASSWORD_MISMATCH"))
                    .andExpect(header().doesNotExist("Set-Cookie"));
        }
        for (String body : new String[]{"{}", "{\"password\":null}", "{\"password\":\"\"}", "{\"password\":\"   \"}"}) {
            mvc.perform(delete("/api/v1/members/me").header("Authorization", "Bearer " + token)
                            .contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.password").isNotEmpty())
                    .andExpect(header().doesNotExist("Set-Cookie"));
        }
        mvc.perform(delete("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/members/me").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete("/api/v1/members/me").header("Authorization", "Bearer invalid")
                        .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"password123\"}"))
                .andExpect(status().isUnauthorized());
        assertThat(members.findById(id)).isNotNull();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM refresh_token WHERE member_id=?", Long.class, id)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_room WHERE room_id=?", Long.class, room)).isEqualTo(1);
    }

    @AfterEach
    void cleanupOwnMembers() {
        for (String email : emails) {
            jdbc.update("DELETE FROM member WHERE email = ?", email);
        }
    }

    @Test
    @DisplayName("가입·로그인·내 정보 조회와 해시 저장·쿠키·응답 형식을 검증한다")
    void signupLoginMe() throws Exception {
        String email = register();
        long id = members.findByEmail(email).getMemberId();
        assertThat(passwordEncoder.matches("password123", members.findById(id).getPassword())).isTrue();
        MvcResult result = login(email);
        JsonNode data = body(result).get("data");
        assertThat(data.get("expiresIn").asLong()).isEqualTo(86400);
        assertThat(data.has("refreshToken")).isFalse();
        Cookie cookie = refreshCookie(result);
        assertThat(cookie.isHttpOnly()).isTrue();
        assertThat(cookie.getPath()).isEqualTo("/api/v1/auth");
        assertThat(cookie.getMaxAge()).isEqualTo(604800);
        assertThat(result.getResponse().getHeader("Set-Cookie")).contains("SameSite=Lax");
        String savedHash = jdbc.queryForObject("SELECT token_hash FROM refresh_token WHERE member_id = ?",
                String.class, id);
        assertThat(savedHash).hasSize(64).isNotEqualTo(cookie.getValue());
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + access(result)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.memberId").value(id))
                .andExpect(jsonPath("$.data.email").value(email))
                .andExpect(jsonPath("$.data.nickname").value("테스트회원"))
                .andExpect(jsonPath("$.data.createdAt").doesNotExist())
                .andExpect(jsonPath("$.data.memberRole").value("USER"))
                .andExpect(jsonPath("$.data.role").doesNotExist())
                .andExpect(jsonPath("$.data.password").doesNotExist());
        assertThat(members.findById(id).getCreatedAt()).isNotNull();
        assertThat(members.findById(id).getUpdatedAt()).isNotNull();
        RefreshToken saved = refreshTokens.findByHash(savedHash);
        assertThat(saved.getRefreshTokenId()).isNotNull();
        assertThat(saved.getMemberId()).isEqualTo(id);
        assertThat(saved.getExpiresAt()).isAfter(Instant.now());
        assertThat(saved.getCreatedAt()).isNotNull();
        assertThat(saved.getUpdatedAt()).isNotNull();
    }

    @Test
    @DisplayName("중복 이메일·잘못된 비밀번호·입력 오류를 구분한다")
    void rejectsInvalidInput() throws Exception {
        String email = register();
        mvc.perform(post("/api/v1/members").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email.toUpperCase(), "password123")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.errorCode").value("EMAIL_DUPLICATED"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email, "wrong")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials("missing@example.com", "wrong")))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_CREDENTIALS"));
        mvc.perform(post("/api/v1/members").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials("bad-email", "short")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.email").exists())
                .andExpect(jsonPath("$.errors.password").exists());
        mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON).content("{"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("누락·만료·변조 Access Token은 공통 401 응답으로 처리한다")
    void accessTokenValidation() throws Exception {
        String email = register();
        Long id = members.findByEmail(email).getMemberId();
        mvc.perform(get("/api/v1/members/me")).andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        String expired = signedToken(id, Instant.now().minusSeconds(10));
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + expired))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("ACCESS_TOKEN_EXPIRED"));
        String valid = provider.issue(id, 0).accessToken();
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer x" + valid))
                .andExpect(status().isUnauthorized()).andExpect(jsonPath("$.success").value(false));
        String nonexistent = provider.issue(Long.MAX_VALUE, 0).accessToken();
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + nonexistent))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("재발급은 쿠키를 교체하고 이전 토큰의 재사용을 거절한다")
    void refreshRotation() throws Exception {
        String email = register();
        Cookie old = refreshCookie(login(email));
        MvcResult result = mvc.perform(post("/api/v1/auth/refresh").cookie(old)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .header("Authorization", "Bearer expired-or-invalid"))
                .andExpect(status().isOk()).andReturn();
        assertThat(refreshCookie(result).getValue()).isNotEqualTo(old.getValue());
        mvc.perform(post("/api/v1/auth/refresh").cookie(old).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("INVALID_REFRESH_TOKEN"))
                .andExpect(header().doesNotExist("Set-Cookie"));
        mvc.perform(post("/api/v1/auth/refresh").header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());
        Cookie current = refreshCookie(result);
        jdbc.update("UPDATE refresh_token SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1 second' WHERE member_id = ?",
                members.findByEmail(email).getMemberId());
        mvc.perform(post("/api/v1/auth/refresh").cookie(current).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("새 로그인은 이전 Refresh Token을 교체한다")
    void onlyOneRefreshPerMember() throws Exception {
        String email = register();
        Cookie old = refreshCookie(login(email));
        login(email);
        Long id = members.findByEmail(email).getMemberId();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE member_id = ?", Long.class, id))
                .isEqualTo(1L);
        mvc.perform(post("/api/v1/auth/refresh").cookie(old).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("쿠키 변경 요청은 CSRF 방어 헤더가 필요하고 허용 출처만 접근할 수 있다")
    void cookieCsrfAndCors() throws Exception {
        String email = register();
        Cookie cookie = refreshCookie(login(email));
        mvc.perform(post("/api/v1/auth/refresh").cookie(cookie))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
        mvc.perform(post("/api/v1/auth/logout").cookie(cookie))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/auth/refresh").cookie(cookie)
                        .header("X-Requested-With", "XMLHttpRequest").header("Origin", "https://evil.example"))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
        mvc.perform(options("/api/v1/auth/refresh").header("Origin", "http://localhost:5173")
                        .header("Access-Control-Request-Method", "POST")
                        .header("Access-Control-Request-Headers", "X-Requested-With"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "http://localhost:5173"))
                .andExpect(header().string("Access-Control-Allow-Credentials", "true"));
    }

    @Test
    @DisplayName("로그아웃은 쿠키와 DB 토큰을 삭제하고 반복 호출에도 204를 반환한다")
    void logout() throws Exception {
        String email = register();
        MvcResult login = login(email);
        Cookie cookie = refreshCookie(login);
        MvcResult result = mvc.perform(post("/api/v1/auth/logout").cookie(cookie)
                        .header("Authorization", "Bearer expired-or-invalid")
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNoContent()).andExpect(content().string("")).andReturn();
        assertThat(refreshCookie(result).getMaxAge()).isZero();
        assertThat(refreshCookie(result).getPath()).isEqualTo("/api/v1/auth");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM refresh_token WHERE member_id = ?",
                Long.class, members.findByEmail(email).getMemberId())).isZero();
        mvc.perform(post("/api/v1/auth/logout").header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/auth/refresh").cookie(cookie).header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("로그아웃 전에 발급된 Access Token은 인증 단계에서 401로 거절한다")
    void logoutInvalidatesIssuedAccessToken() throws Exception {
        String email = register();
        long id = members.findByEmail(email).getMemberId();
        MvcResult login = login(email);
        String token = access(login);
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        assertThat(members.findById(id).getTokenVersion()).isZero();

        mvc.perform(post("/api/v1/auth/logout").cookie(refreshCookie(login))
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNoContent());

        assertThat(members.findById(id).getTokenVersion()).isEqualTo(1);
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
    }

    @Test
    @DisplayName("로그아웃 직후 같은 초에 다시 로그인해도 첫 토큰만 거절하고 새 토큰은 허용한다")
    void reloginAfterLogoutRejectsOnlyPreviousToken() throws Exception {
        String email = register();
        MvcResult first = login(email);
        String firstToken = access(first);
        mvc.perform(post("/api/v1/auth/logout").cookie(refreshCookie(first))
                        .header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNoContent());
        String secondToken = access(login(email));

        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + firstToken))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + secondToken))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("Refresh 쿠키 없는 로그아웃은 회원을 식별하지 못해 204만 반환하고 Access Token은 유효하다")
    void logoutWithoutRefreshCookieCannotIdentifyMember() throws Exception {
        String email = register();
        long id = members.findByEmail(email).getMemberId();
        String token = access(login(email));

        mvc.perform(post("/api/v1/auth/logout").header("X-Requested-With", "XMLHttpRequest"))
                .andExpect(status().isNoContent());

        assertThat(members.findById(id).getTokenVersion()).isZero();
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    @DisplayName("관리자 경로는 현재 DB 권한으로 검사한다")
    void adminAuthorization() throws Exception {
        String email = register();
        String token = access(login(email));
        mvc.perform(get("/api/v1/admin/auth-test").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden()).andExpect(jsonPath("$.errorCode").value("FORBIDDEN"));
        jdbc.update("UPDATE member SET member_role = 'ADMIN' WHERE email = ?", email);
        mvc.perform(get("/api/v1/members/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.memberRole").value("ADMIN"));
        mvc.perform(get("/api/v1/admin/auth-test").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        jdbc.update("UPDATE member SET member_role = 'USER' WHERE email = ?", email);
        mvc.perform(get("/api/v1/admin/auth-test").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("PostgreSQL에서 같은 Refresh Token으로 동시 재발급하면 하나만 성공한다")
    void concurrentRefresh() throws Exception {
        String email = register();
        String raw = refreshCookie(login(email)).getValue();
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
            Callable<Boolean> task = () -> {
                start.await();
                try { authService.refresh(raw); return true; }
                catch (com.ssafy.jilpungnodong.exception.BusinessException ex) { return false; }
            };
            Future<Boolean> first = executor.submit(task);
            Future<Boolean> second = executor.submit(task);
            start.countDown();
            assertThat(List.of(first.get(10, TimeUnit.SECONDS), second.get(10, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(true, false);
        }
    }

    private String register() throws Exception {
        String email = "auth-test-" + UUID.randomUUID() + "@example.com";
        emails.add(email);
        mvc.perform(post("/api/v1/members").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email, "password123")))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.data.nickname").value("테스트회원"))
                .andExpect(jsonPath("$.data.createdAt").doesNotExist())
                .andExpect(jsonPath("$.data.memberRole").value("USER"))
                .andExpect(jsonPath("$.data.password").doesNotExist());
        return email;
    }

    private MvcResult login(String email) throws Exception {
        return mvc.perform(post("/api/v1/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(credentials(email, "password123")))
                .andExpect(status().isOk()).andReturn();
    }

    private String credentials(String email, String password) {
        return json.writeValueAsString(java.util.Map.of("email", email, "password", password, "nickname", "테스트회원"));
    }

    private JsonNode body(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private String access(MvcResult result) throws Exception {
        return body(result).get("data").get("accessToken").asString();
    }

    private Cookie refreshCookie(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("refresh_token");
        assertThat(cookie).isNotNull();
        return cookie;
    }

    private String signedToken(Long memberId, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(properties.issuer()).subject(memberId.toString())
                .issuedAt(expiresAt.minusSeconds(60)).notBefore(expiresAt.minusSeconds(60))
                .expiresAt(expiresAt).id(UUID.randomUUID().toString()).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    @RestController
    static class AdminProbe {
        @GetMapping("/api/v1/admin/auth-test")
        String probe() { return "ok"; }
    }
}
