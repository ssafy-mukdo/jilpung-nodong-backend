package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.security.jwt.JwtProperties;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 관리자 지표 조회 API. 테스트 DB 에 이미 다른 테스트가 남긴 행이 있을 수 있어 2001~2002년과 2500년 구간에만
 * 행을 넣고, 거의 모든 요청에 from 과 to 를 붙여 그 구간만 보게 한다. 구간의 행은 매 테스트 전후에 지운다.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=${AUTH_TEST_DB_URL}",
        "spring.datasource.username=${AUTH_TEST_DB_USERNAME:auth_test}",
        "spring.datasource.password=${AUTH_TEST_DB_PASSWORD:}",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema.sql"
})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class AdminMetricsApiTest {

    private static final String SUMMARY = "/api/v1/admin/metrics/summary";
    private static final String REQUESTS = "/api/v1/admin/metrics/requests";

    private static final String FROM = "2001-01-01T00:00:00Z";
    private static final String TO = "2002-01-01T00:00:00Z";
    private static final Instant BASE = Instant.parse("2001-03-01T00:00:00Z");

    private static final Set<String> ITEM_FIELDS = Set.of(
            "requestId", "responseType", "status", "faqSimilarity", "jevResult", "llmCallCount",
            "inputTokens", "outputTokens", "embeddingTokens", "modelUsage", "latencyMs", "createdAt", "errorCode");

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtEncoder encoder;
    @Autowired JwtProperties properties;
    @Autowired JwtTokenProvider provider;

    private final List<String> emails = new ArrayList<>();
    private Long adminId;
    private Long userId;
    private Long userMessageId;
    private String adminToken;
    private String userToken;

    @BeforeEach
    void setUp() {
        clearRange();
        adminId = insertMember("ADMIN");
        userId = insertMember("USER");
        Long roomId = jdbc.queryForObject(
                "INSERT INTO chat_room (member_id, title) VALUES (?, '지표 조회 테스트') RETURNING room_id",
                Long.class, adminId);
        userMessageId = jdbc.queryForObject(
                "INSERT INTO chat_message (room_id, message_role, content) VALUES (?, 'USER', '비밀-질문-본문') "
                        + "RETURNING message_id",
                Long.class, roomId);
        adminToken = provider.issue(adminId, 0).accessToken();
        userToken = provider.issue(userId, 0).accessToken();
    }

    @AfterEach
    void tearDown() {
        clearRange();
        for (String email : emails) {
            jdbc.update("DELETE FROM member WHERE email = ?", email);
        }
        emails.clear();
    }

    // ----- 인증과 권한 -----

    @Test
    @DisplayName("토큰이 없으면 두 API 모두 401 UNAUTHORIZED 이다")
    void missingToken() throws Exception {
        for (String path : List.of(SUMMARY, REQUESTS)) {
            mvc.perform(request(path, null))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        }
    }

    @Test
    @DisplayName("위조된 토큰이면 두 API 모두 401 UNAUTHORIZED 이다")
    void forgedToken() throws Exception {
        for (String path : List.of(SUMMARY, REQUESTS)) {
            mvc.perform(request(path, "x" + adminToken))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        }
    }

    @Test
    @DisplayName("만료된 토큰이면 두 API 모두 401 ACCESS_TOKEN_EXPIRED 이다")
    void expiredToken() throws Exception {
        String expired = signedToken(adminId, Instant.now().minusSeconds(10));

        for (String path : List.of(SUMMARY, REQUESTS)) {
            mvc.perform(request(path, expired))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.errorCode").value("ACCESS_TOKEN_EXPIRED"));
        }
    }

    @Test
    @DisplayName("일반 회원이면 두 API 모두 403 FORBIDDEN 이다")
    void userIsForbidden() throws Exception {
        save(seed(BASE, "SUCCESS").type("LLM"));

        for (String path : List.of(SUMMARY, REQUESTS)) {
            mvc.perform(request(path, userToken, "from", FROM, "to", TO))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.errorCode").value("FORBIDDEN"))
                    .andExpect(jsonPath("$.data").doesNotExist());
        }
    }

    @Test
    @DisplayName("관리자는 두 API 모두 200 이고 기간 없이도 조회된다")
    void adminIsAllowed() throws Exception {
        save(seed(BASE, "SUCCESS").type("LLM"));
        save(seed(BASE.plusSeconds(1), "FAILED").type("LLM"));

        // 기간 없이는 다른 테스트가 남긴 행이 섞일 수 있어 200 과 모양만 본다.
        mvc.perform(request(SUMMARY, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.totalRequests").isNumber());
        mvc.perform(request(REQUESTS, adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andExpect(jsonPath("$.data.content").isArray());

        // 시드 기간으로 좁히면 심은 행 수와 정확히 같아야 한다.
        assertThat(data(SUMMARY, "from", FROM, "to", TO).get("totalRequests").asLong()).isEqualTo(2);
        assertThat(data(REQUESTS, "from", FROM, "to", TO).get("content").size()).isEqualTo(2);
    }

    // ----- 요약 -----

    @Test
    @DisplayName("요약은 상태별 건수와 응답 종류, 호출 수, 토큰 합계, 토큰 누락 건수, 평균 지연을 센다")
    void summaryAggregates() throws Exception {
        save(seed(BASE.plusSeconds(1), "SUCCESS").type("LLM").calls(2).tokens(100L, 50L).embedding(7L).latency(1000L));
        save(seed(BASE.plusSeconds(2), "SUCCESS").type("FAQ").latency(1001L));
        save(seed(BASE.plusSeconds(3), "SUCCESS").type("LLM").calls(1).tokens(30L, null).latency(1001L));
        save(seed(BASE.plusSeconds(4), "FAILED").type("LLM").calls(1).latency(9000L));
        save(seed(BASE.plusSeconds(5), "CANCELLED"));
        save(seed(BASE.plusSeconds(6), "RUNNING").calls(1));
        save(seed(BASE.plusSeconds(7), "FAILED").type("LLM").calls(1).tokens(10L, 5L).latency(500L));

        JsonNode data = data(SUMMARY, "from", FROM, "to", TO);

        assertThat(data.get("totalRequests").asLong()).isEqualTo(7);
        assertThat(data.get("successRequests").asLong()).isEqualTo(3);
        assertThat(data.get("failedRequests").asLong()).isEqualTo(2);
        assertThat(data.get("cancelledRequests").asLong()).isEqualTo(1);
        assertThat(data.get("runningRequests").asLong()).isEqualTo(1);
        assertThat(data.get("faqResponses").asLong()).isEqualTo(1);
        assertThat(data.get("llmResponses").asLong()).isEqualTo(4);
        assertThat(data.get("llmCallCount").asLong()).isEqualTo(6);
        assertThat(data.get("inputTokens").asLong()).isEqualTo(140);
        assertThat(data.get("outputTokens").asLong()).isEqualTo(55);
        assertThat(data.get("embeddingTokens").asLong()).isEqualTo(7);
        // 끝난 LLM 요청 중 입력이나 출력 토큰이 비어 있는 것: 세 번째(출력 없음)와 네 번째. RUNNING 은 세지 않는다.
        assertThat(data.get("tokenMissingRequests").asLong()).isEqualTo(2);
        // 성공한 요청의 지연만 평균한다: (1000 + 1001 + 1001) / 3 = 1000.67 -> 1001
        assertThat(data.get("averageLatencyMs").asLong()).isEqualTo(1001);
        assertThat(data.propertyNames()).doesNotContain("totalCost", "cost", "jevCost");
    }

    @Test
    @DisplayName("보고된 토큰이 하나도 없으면 합계와 평균은 null 이고 호출 수는 합계를 낸다")
    void summaryNullWhenNothingReported() throws Exception {
        save(seed(BASE.plusSeconds(1), "SUCCESS").type("LLM").calls(2));
        save(seed(BASE.plusSeconds(2), "FAILED").type("LLM").calls(1));
        save(seed(BASE.plusSeconds(3), "RUNNING"));

        JsonNode data = data(SUMMARY, "from", FROM, "to", TO);

        assertThat(data.get("totalRequests").asLong()).isEqualTo(3);
        assertThat(data.get("llmCallCount").asLong()).isEqualTo(3);
        assertThat(data.get("inputTokens").isNull()).isTrue();
        assertThat(data.get("outputTokens").isNull()).isTrue();
        assertThat(data.get("embeddingTokens").isNull()).isTrue();
        assertThat(data.get("tokenMissingRequests").asLong()).isEqualTo(2);
        // 성공한 요청이 지연을 보고하지 않았으면 평균도 없다
        assertThat(data.get("averageLatencyMs").isNull()).isTrue();
    }

    @Test
    @DisplayName("토큰이 null 인 행은 합계에서 빠지고 값이 있는 행끼리만 더한다")
    void summarySumsOnlyReportedTokens() throws Exception {
        save(seed(BASE.plusSeconds(1), "SUCCESS").type("LLM").calls(1).tokens(100L, null));
        save(seed(BASE.plusSeconds(2), "SUCCESS").type("LLM").calls(1).tokens(null, 20L));
        save(seed(BASE.plusSeconds(3), "SUCCESS").type("LLM").calls(1).tokens(5L, 6L).embedding(3L));

        JsonNode data = data(SUMMARY, "from", FROM, "to", TO);

        assertThat(data.get("inputTokens").asLong()).isEqualTo(105);
        assertThat(data.get("outputTokens").asLong()).isEqualTo(26);
        assertThat(data.get("embeddingTokens").asLong()).isEqualTo(3);
        assertThat(data.get("tokenMissingRequests").asLong()).isEqualTo(2);
    }

    @Test
    @DisplayName("행이 하나도 없는 기간은 건수 0 과 null 합계로 200 이다")
    void summaryEmptyPeriod() throws Exception {
        JsonNode data = data(SUMMARY, "from", FROM, "to", TO);

        for (String field : List.of("totalRequests", "successRequests", "failedRequests", "cancelledRequests",
                "runningRequests", "faqResponses", "llmResponses", "llmCallCount", "tokenMissingRequests")) {
            assertThat(data.get(field).isNumber()).as(field).isTrue();
            assertThat(data.get(field).asLong()).as(field).isZero();
        }
        for (String field : List.of("inputTokens", "outputTokens", "embeddingTokens", "averageLatencyMs")) {
            assertThat(data.has(field)).as(field).isTrue();
            assertThat(data.get(field).isNull()).as(field).isTrue();
        }
    }

    @Test
    @DisplayName("기간은 from 이상 to 미만이고 마이크로초 단위까지 경계를 지킨다")
    void summaryPeriodBoundaries() throws Exception {
        Instant from = Instant.parse("2001-05-01T00:00:00Z");
        Instant to = Instant.parse("2001-06-01T00:00:00Z");
        save(seed(from.minusNanos(1_000), "SUCCESS"));
        save(seed(from, "SUCCESS"));
        save(seed(to.minusNanos(1_000), "FAILED"));
        save(seed(to, "SUCCESS"));

        JsonNode data = data(SUMMARY, "from", from.toString(), "to", to.toString());

        assertThat(data.get("totalRequests").asLong()).isEqualTo(2);
        assertThat(data.get("successRequests").asLong()).isEqualTo(1);
        assertThat(data.get("failedRequests").asLong()).isEqualTo(1);

        // to 만 주면 to 직전까지, from 만 주면 from 부터 포함한다
        assertThat(data(SUMMARY, "to", from.toString()).get("totalRequests").asLong()).isEqualTo(1);
        save(seed(Instant.parse("2500-01-01T00:00:00Z"), "SUCCESS"));
        save(seed(Instant.parse("2500-01-01T00:00:00.000001Z"), "SUCCESS"));
        save(seed(Instant.parse("2499-12-31T23:59:59.999999Z"), "SUCCESS"));
        assertThat(data(SUMMARY, "from", "2500-01-01T00:00:00Z").get("totalRequests").asLong()).isEqualTo(2);
    }

    @Test
    @DisplayName("from 과 to 는 오프셋이 달라도 같은 시각이면 같은 기간이다")
    void summaryAcceptsOffsets() throws Exception {
        save(seed(Instant.parse("2001-05-01T00:00:00Z"), "SUCCESS"));
        save(seed(Instant.parse("2001-05-01T00:00:01Z"), "SUCCESS"));

        // 일부러 + 를 그대로 둔다. MockMvc 는 param 값을 디코딩 없이 컨트롤러에 넘긴다.
        JsonNode plus = data(SUMMARY, "from", "2001-05-01T09:00:00+09:00", "to", "2001-05-01T09:00:01+09:00");
        JsonNode zulu = data(SUMMARY, "from", "2001-05-01T00:00:00Z", "to", "2001-05-01T00:00:01Z");
        JsonNode minus = data(SUMMARY, "from", "2001-04-30T19:00:00-05:00", "to", "2001-04-30T19:00:01-05:00");

        assertThat(plus.get("totalRequests").asLong()).isEqualTo(1);
        assertThat(zulu.get("totalRequests").asLong()).isEqualTo(1);
        assertThat(minus.get("totalRequests").asLong()).isEqualTo(1);
    }

    @Test
    @DisplayName("from 과 to 형식이 틀리면 400 VALIDATION_ERROR 이고 입력값을 응답에 되돌리지 않는다")
    void invalidPeriod() throws Exception {
        List<String> invalid = List.of(
                "2001-01-01",
                "",
                " ",
                "marker-not-a-date",
                "2001-01-01T00:00:00",
                "2001-01-01T09:00:00 09:00",
                "2001-13-01T00:00:00Z",
                "2001-02-30T00:00:00Z",
                "+10000-01-01T00:00:00Z",
                "0000-01-01T00:00:00Z",
                "-0001-01-01T00:00:00Z",
                "1700000000",
                "2001-01-01T00:00:00Z marker-tail");

        for (String path : List.of(SUMMARY, REQUESTS)) {
            for (String value : invalid) {
                expectBadRequest(path, value, "from", value);
                expectBadRequest(path, value, "to", value);
            }
        }
    }

    @Test
    @DisplayName("from 이 to 와 같거나 더 늦으면 400 이다")
    void periodOrder() throws Exception {
        for (String path : List.of(SUMMARY, REQUESTS)) {
            expectBadRequest(path, null, "from", TO, "to", FROM);
            expectBadRequest(path, null, "from", FROM, "to", FROM);
            // 오프셋이 달라도 같은 시각이면 같은 값이다
            expectBadRequest(path, null, "from", "2001-01-01T09:00:00+09:00", "to", FROM);
        }
    }

    // ----- 요청 목록: 응답 모양 -----

    @Test
    @DisplayName("목록 항목은 정해진 필드만 담고 질문, 회원, 방, 검증 상세는 담지 않는다")
    void itemFieldsAreWhitelisted() throws Exception {
        UUID withUsage = save(seed(BASE.plusSeconds(2), "SUCCESS").type("LLM").calls(2).tokens(100L, 50L)
                .embedding(7L).latency(1234L).faq(0.8125).jev("PASS")
                .usage("{\"calls\":[{\"model\":\"m1\",\"inputTokens\":100,\"outputTokens\":50}]}")
                .jevMetrics("{\"secret\":\"jev-secret-value\"}").message(userMessageId));
        UUID running = save(seed(BASE.plusSeconds(1), "RUNNING").message(userMessageId));
        UUID failed = save(seed(BASE, "FAILED").type("LLM").errorCode("TOOL_UNAVAILABLE").message(userMessageId));

        MvcBody body = bodyOf(REQUESTS, "from", FROM, "to", TO);
        JsonNode content = body.data().get("content");

        assertThat(content).hasSize(3);
        for (JsonNode item : content) {
            assertThat(item.propertyNames()).containsExactlyInAnyOrderElementsOf(ITEM_FIELDS);
        }
        JsonNode first = content.get(0);
        assertThat(first.get("requestId").asString()).isEqualTo(withUsage.toString());
        assertThat(first.get("responseType").asString()).isEqualTo("LLM");
        assertThat(first.get("status").asString()).isEqualTo("SUCCESS");
        assertThat(first.get("faqSimilarity").asDouble()).isEqualTo(0.8125);
        assertThat(first.get("jevResult").asString()).isEqualTo("PASS");
        assertThat(first.get("llmCallCount").asInt()).isEqualTo(2);
        assertThat(first.get("inputTokens").asLong()).isEqualTo(100);
        assertThat(first.get("outputTokens").asLong()).isEqualTo(50);
        assertThat(first.get("embeddingTokens").asLong()).isEqualTo(7);
        assertThat(first.get("latencyMs").asLong()).isEqualTo(1234);
        assertThat(Instant.parse(first.get("createdAt").asString())).isEqualTo(BASE.plusSeconds(2));
        // 문자열로 한 번 더 감싼 JSON 이 아니라 JSON 객체 그대로여야 한다
        assertThat(first.get("modelUsage").isObject()).isTrue();
        assertThat(first.get("modelUsage").get("calls").get(0).get("model").asString()).isEqualTo("m1");
        assertThat(first.get("errorCode").isNull()).isTrue();

        JsonNode second = content.get(1);
        assertThat(second.get("requestId").asString()).isEqualTo(running.toString());
        assertThat(second.get("status").asString()).isEqualTo("RUNNING");
        assertThat(second.get("responseType").isNull()).isTrue();
        assertThat(second.get("modelUsage").isNull()).isTrue();
        assertThat(second.get("latencyMs").isNull()).isTrue();
        assertThat(second.get("inputTokens").isNull()).isTrue();
        assertThat(second.get("llmCallCount").asInt()).isZero();
        assertThat(second.get("errorCode").isNull()).isTrue();

        JsonNode third = content.get(2);
        assertThat(third.get("requestId").asString()).isEqualTo(failed.toString());
        assertThat(third.get("status").asString()).isEqualTo("FAILED");
        assertThat(third.get("errorCode").asString()).isEqualTo("TOOL_UNAVAILABLE");

        for (String forbidden : List.of("jev-secret-value", "비밀-질문-본문", "jevMetrics", "jev_metrics",
                "userMessageId", "user_message_id", "memberId", "roomId", "email", "nickname")) {
            assertThat(body.text()).as(forbidden).doesNotContain(forbidden);
        }
    }

    // ----- 요청 목록: 필터와 정렬 -----

    @Test
    @DisplayName("상태와 응답 종류 필터는 각각 그리고 함께 적용된다")
    void filters() throws Exception {
        UUID successLlm = save(seed(BASE.plusSeconds(1), "SUCCESS").type("LLM"));
        UUID successFaq = save(seed(BASE.plusSeconds(2), "SUCCESS").type("FAQ"));
        UUID failedLlm = save(seed(BASE.plusSeconds(3), "FAILED").type("LLM"));
        UUID cancelled = save(seed(BASE.plusSeconds(4), "CANCELLED"));
        UUID running = save(seed(BASE.plusSeconds(5), "RUNNING"));

        assertThat(ids(REQUESTS, "from", FROM, "to", TO))
                .containsExactly(running, cancelled, failedLlm, successFaq, successLlm);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "status", "SUCCESS"))
                .containsExactly(successFaq, successLlm);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "status", "FAILED")).containsExactly(failedLlm);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "status", "CANCELLED")).containsExactly(cancelled);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "status", "RUNNING")).containsExactly(running);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "responseType", "LLM"))
                .containsExactly(failedLlm, successLlm);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "responseType", "FAQ")).containsExactly(successFaq);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "status", "SUCCESS", "responseType", "LLM"))
                .containsExactly(successLlm);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "status", "CANCELLED", "responseType", "LLM")).isEmpty();
    }

    @Test
    @DisplayName("기간은 목록에도 from 이상 to 미만으로 적용된다")
    void listPeriodBoundaries() throws Exception {
        Instant from = Instant.parse("2001-05-01T00:00:00Z");
        Instant to = Instant.parse("2001-06-01T00:00:00Z");
        UUID before = save(seed(from.minusNanos(1_000), "SUCCESS"));
        UUID atFrom = save(seed(from, "SUCCESS"));
        UUID justBeforeTo = save(seed(to.minusNanos(1_000), "SUCCESS"));
        UUID atTo = save(seed(to, "SUCCESS"));

        List<UUID> inside = ids(REQUESTS, "from", from.toString(), "to", to.toString());

        assertThat(inside).containsExactly(justBeforeTo, atFrom);
        assertThat(ids(REQUESTS, "to", from.toString())).containsExactly(before);
        assertThat(inside).doesNotContain(before, atTo);
    }

    @Test
    @DisplayName("최신순이고 같은 시각이면 request_id 내림차순이다")
    void newestFirst() throws Exception {
        UUID oldest = save(seed(BASE, "SUCCESS"));
        UUID newest = save(seed(BASE.plusSeconds(10), "SUCCESS"));
        UUID middle = save(seed(BASE.plusSeconds(5), "SUCCESS"));
        UUID tieA = save(seed(BASE.plusSeconds(7), "SUCCESS"));
        UUID tieB = save(seed(BASE.plusSeconds(7), "SUCCESS"));

        List<UUID> actual = ids(REQUESTS, "from", FROM, "to", TO);

        assertThat(actual).hasSize(5);
        assertThat(actual.get(0)).isEqualTo(newest);
        assertThat(actual.subList(1, 3)).containsExactlyInAnyOrder(tieA, tieB);
        assertThat(actual.get(3)).isEqualTo(middle);
        assertThat(actual.get(4)).isEqualTo(oldest);
        assertThat(actual).containsExactlyElementsOf(orderedIdsFromSql());

        JsonNode page = data(REQUESTS, "from", FROM, "to", TO);
        assertThat(page.get("hasNext").asBoolean()).isFalse();
        assertThat(page.get("nextCursor").isNull()).isTrue();
    }

    // ----- 요청 목록: 커서 -----

    @Test
    @DisplayName("커서로 끝까지 따라가면 중복과 누락 없이 같은 시각과 마이크로초 차이가 있는 행도 순서대로 나온다")
    void cursorTraversal() throws Exception {
        // 서로 다른 시각, 마이크로초 단위로만 다른 시각, 완전히 같은 시각이 섞여 있다
        for (int i = 0; i < 6; i++) {
            save(seed(BASE.plusSeconds(i * 60L), "SUCCESS"));
        }
        for (int i = 0; i < 12; i++) {
            save(seed(BASE.plusSeconds(1000).plusNanos(i * 1_000L), "SUCCESS"));
        }
        for (int i = 0; i < 7; i++) {
            save(seed(BASE.plusSeconds(2000).plusNanos(123_457_000L), "FAILED"));
        }
        for (int i = 0; i < 3; i++) {
            save(seed(BASE.plusSeconds(2000).plusNanos(123_456_000L), "SUCCESS"));
        }
        List<UUID> expected = orderedIdsFromSql();
        assertThat(expected).hasSize(28);

        for (int size : new int[]{1, 2, 3, 4, 7, 10, 27, 28, 29, 100}) {
            List<UUID> traversed = traverse(size);

            assertThat(traversed).as("size=" + size).containsExactlyElementsOf(expected);
            assertThat(new HashSet<>(traversed)).as("size=" + size + " distinct").hasSize(expected.size());
        }
    }

    @Test
    @DisplayName("마지막 쪽은 hasNext false 이고 nextCursor 가 null 이며 딱 맞는 크기에서도 다음 쪽이 없다")
    void lastPage() throws Exception {
        for (int i = 0; i < 6; i++) {
            save(seed(BASE.plusSeconds(i), "SUCCESS"));
        }

        JsonNode exact = data(REQUESTS, "from", FROM, "to", TO, "size", "6");
        assertThat(exact.get("content")).hasSize(6);
        assertThat(exact.get("hasNext").asBoolean()).isFalse();
        assertThat(exact.get("nextCursor").isNull()).isTrue();

        JsonNode partial = data(REQUESTS, "from", FROM, "to", TO, "size", "5");
        assertThat(partial.get("content")).hasSize(5);
        assertThat(partial.get("hasNext").asBoolean()).isTrue();
        assertThat(partial.get("nextCursor").asString()).isNotBlank();

        JsonNode rest = data(REQUESTS, "from", FROM, "to", TO, "size", "5", "cursor",
                partial.get("nextCursor").asString());
        assertThat(rest.get("content")).hasSize(1);
        assertThat(rest.get("hasNext").asBoolean()).isFalse();
        assertThat(rest.get("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("커서는 Base64URL JSON 이고 직접 만든 커서도 같은 규칙으로 동작한다")
    void handBuiltCursor() throws Exception {
        UUID oldest = save(seed(BASE, "SUCCESS"));
        UUID middle = save(seed(BASE.plusSeconds(10), "SUCCESS"));
        UUID newest = save(seed(BASE.plusSeconds(20), "SUCCESS"));

        String cursor = encode("{\"createdAt\":\"" + BASE.plusSeconds(10) + "\",\"requestId\":\"" + middle + "\"}");
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "cursor", cursor)).containsExactly(oldest);

        // 대문자 UUID 도 같은 값으로 받는다
        String upper = encode("{\"createdAt\":\"" + BASE.plusSeconds(20) + "\",\"requestId\":\""
                + newest.toString().toUpperCase() + "\"}");
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "cursor", upper)).containsExactly(middle, oldest);
    }

    @Test
    @DisplayName("깨졌거나 너무 길거나 형식이 틀린 커서는 400 이고 입력값을 되돌리지 않는다")
    void invalidCursor() throws Exception {
        save(seed(BASE, "SUCCESS"));
        String time = "\"createdAt\":\"" + BASE + "\"";
        String uuid = "\"requestId\":\"" + UUID.randomUUID() + "\"";
        List<String> invalid = List.of(
                "",
                "!!!marker-broken-base64!!!",
                "A",
                "A".repeat(1025),
                encode("not json marker"),
                encode("null"),
                encode("[]"),
                encode("{}"),
                encode("{" + time + "}"),
                encode("{" + uuid + "}"),
                encode("{" + time + ",\"requestId\":\"not-a-uuid-marker\"}"),
                encode("{" + time + ",\"requestId\":\"1-1-1-1-1\"}"),
                encode("{" + time + ",\"requestId\":123}"),
                encode("{\"createdAt\":\"not-a-time-marker\"," + uuid + "}"),
                encode("{\"createdAt\":\"+10000-01-01T00:00:00Z\"," + uuid + "}"),
                encode("{\"createdAt\":\"0000-01-01T00:00:00Z\"," + uuid + "}"),
                encode("{\"createdAt\":99999999999999999999999," + uuid + "}"),
                encode("{\"createdAt\":null," + uuid + "}"));

        for (String cursor : invalid) {
            expectBadRequest(REQUESTS, cursor, "from", FROM, "to", TO, "cursor", cursor);
        }
    }

    @Test
    @DisplayName("정확히 1024자인 커서는 길이 때문에 거절하지 않고 1025자부터 400 이다")
    void cursorLengthLimit() throws Exception {
        save(seed(BASE, "SUCCESS"));
        // 이 커서의 createdAt 은 행보다 1초 앞이라 뒤쪽에 남는 행이 없다. 공백으로 원문을 768바이트(인코딩 1024자)로 채운다.
        String base = "{\"createdAt\":\"" + BASE.minusSeconds(1) + "\",\"requestId\":\"" + UUID.randomUUID() + "\"}";
        String atLimit = encode(base.substring(0, base.length() - 1) + " ".repeat(768 - base.length()) + "}");
        String overLimit = encode(base.substring(0, base.length() - 1) + " ".repeat(771 - base.length()) + "}");

        assertThat(atLimit).hasSize(1024);
        assertThat(overLimit).hasSize(1028);
        assertThat(ids(REQUESTS, "from", FROM, "to", TO, "cursor", atLimit)).isEmpty();
        expectBadRequest(REQUESTS, overLimit, "from", FROM, "to", TO, "cursor", overLimit);
    }

    // ----- 요청 목록: size 와 필터 값 검증 -----

    @Test
    @DisplayName("size 는 1 에서 100 까지만 받고 숫자가 아니면 400 이다")
    void sizeBounds() throws Exception {
        for (int i = 0; i < 3; i++) {
            save(seed(BASE.plusSeconds(i), "SUCCESS"));
        }

        for (String size : List.of("0", "-1", "101", "1000", "abcdef", "1.5", "99999999999999999999")) {
            expectBadRequest(REQUESTS, size.matches("[a-z]+") ? size : null, "from", FROM, "to", TO, "size", size);
        }
        assertThat(data(REQUESTS, "from", FROM, "to", TO, "size", "1").get("content")).hasSize(1);
        assertThat(data(REQUESTS, "from", FROM, "to", TO, "size", "100").get("content")).hasSize(3);
        assertThat(data(REQUESTS, "from", FROM, "to", TO).get("content")).hasSize(3);
    }

    @Test
    @DisplayName("알 수 없거나 비었거나 소문자인 status 와 responseType 은 400 이다")
    void invalidFilters() throws Exception {
        save(seed(BASE, "SUCCESS").type("LLM"));

        for (String value : List.of("DONE", "success", "Success", "", " ", "SUCCESS ", "marker-unknown", "ALL")) {
            expectBadRequest(REQUESTS, value, "from", FROM, "to", TO, "status", value);
        }
        for (String value : List.of("MCP", "llm", "Faq", "", " ", "LLM ", "marker-unknown", "ALL")) {
            expectBadRequest(REQUESTS, value, "from", FROM, "to", TO, "responseType", value);
        }
        // 응답 종류에 상태 이름을 넣어도, 상태에 응답 종류 이름을 넣어도 받지 않는다
        expectBadRequest(REQUESTS, null, "from", FROM, "to", TO, "responseType", "SUCCESS");
        expectBadRequest(REQUESTS, null, "from", FROM, "to", TO, "status", "LLM");
    }

    // ----- 도우미 -----

    private MockHttpServletRequestBuilder request(String path, String token, String... keyValues) {
        MockHttpServletRequestBuilder builder = get(path);
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        for (int i = 0; i < keyValues.length; i += 2) {
            builder.param(keyValues[i], keyValues[i + 1]);
        }
        return builder;
    }

    /** 관리자로 호출해 200 을 확인하고 응답 본문 문자열과 data 를 함께 돌려준다. */
    private MvcBody bodyOf(String path, String... keyValues) throws Exception {
        String text = mvc.perform(request(path, adminToken, keyValues))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success").value(true))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return new MvcBody(text, json.readTree(text).get("data"));
    }

    private JsonNode data(String path, String... keyValues) throws Exception {
        return bodyOf(path, keyValues).data();
    }

    private List<UUID> ids(String path, String... keyValues) throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (JsonNode item : data(path, keyValues).get("content")) {
            ids.add(UUID.fromString(item.get("requestId").asString()));
        }
        return ids;
    }

    /** 관리자로 호출해 400 VALIDATION_ERROR 를 확인한다. echoed 가 비어 있지 않으면 응답에 그 값이 없어야 한다. */
    private void expectBadRequest(String path, String echoed, String... keyValues) throws Exception {
        String text = mvc.perform(request(path, adminToken, keyValues))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        if (echoed != null && echoed.strip().length() >= 3) {
            // 키 이름(success 등)과 겹치는 값이 있어 본문 전체가 아니라 값만 본다
            JsonNode error = json.readTree(text);
            String values = error.get("errorCode").asString() + "|" + error.get("message").asString()
                    + "|" + error.get("errors");
            assertThat(values).as(path + " " + String.join("=", keyValues)).doesNotContain(echoed.strip());
        }
    }

    /** 커서를 size 개씩 끝까지 따라가며 요청 id 를 순서대로 모은다. 무한 반복을 막으려고 쪽 수를 제한한다. */
    private List<UUID> traverse(int size) throws Exception {
        List<UUID> all = new ArrayList<>();
        String cursor = null;
        for (int page = 0; page < 200; page++) {
            JsonNode data = cursor == null
                    ? data(REQUESTS, "from", FROM, "to", TO, "size", String.valueOf(size))
                    : data(REQUESTS, "from", FROM, "to", TO, "size", String.valueOf(size), "cursor", cursor);
            for (JsonNode item : data.get("content")) {
                all.add(UUID.fromString(item.get("requestId").asString()));
            }
            if (!data.get("hasNext").asBoolean()) {
                assertThat(data.get("nextCursor").isNull()).isTrue();
                return all;
            }
            assertThat(data.get("content")).hasSize(size);
            cursor = data.get("nextCursor").asString();
            assertThat(cursor).isNotBlank();
        }
        throw new AssertionError("커서가 끝나지 않는다: size=" + size);
    }

    /**
     * 기대 순서는 Java 의 UUID 비교가 아니라 같은 ORDER BY 를 쓴 SQL 로 얻는다.
     * Java 의 UUID.compareTo 는 부호 있는 long 비교라 PostgreSQL 의 바이트 순서와 다르다.
     */
    private List<UUID> orderedIdsFromSql() {
        return jdbc.queryForList(
                        "SELECT CAST(request_id AS text) FROM chat_metrics "
                                + "WHERE created_at >= TIMESTAMPTZ '2001-01-01 00:00:00+00' "
                                + "AND created_at < TIMESTAMPTZ '2002-01-01 00:00:00+00' "
                                + "ORDER BY created_at DESC, request_id DESC",
                        String.class)
                .stream()
                .map(UUID::fromString)
                .toList();
    }

    private String encode(String rawJson) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(rawJson.getBytes(StandardCharsets.UTF_8));
    }

    private Long insertMember(String role) {
        String email = "metrics-" + role.toLowerCase() + "-" + UUID.randomUUID() + "@example.com";
        emails.add(email);
        return jdbc.queryForObject(
                "INSERT INTO member (email, password, nickname, member_role) VALUES (?, 'test-hash', '지표테스트', ?) "
                        + "RETURNING member_id",
                Long.class, email, role);
    }

    private void clearRange() {
        jdbc.update("DELETE FROM chat_metrics WHERE created_at < TIMESTAMPTZ '2003-01-01 00:00:00+00' "
                + "OR created_at >= TIMESTAMPTZ '2499-01-01 00:00:00+00'");
    }

    private String signedToken(Long memberId, Instant expiresAt) {
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(properties.issuer()).subject(memberId.toString())
                .issuedAt(expiresAt.minusSeconds(60)).notBefore(expiresAt.minusSeconds(60))
                .expiresAt(expiresAt).id(UUID.randomUUID().toString()).build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }

    private Seed seed(Instant createdAt, String status) {
        return new Seed(createdAt, status);
    }

    private UUID save(Seed seed) {
        jdbc.update(
                "INSERT INTO chat_metrics (request_id, user_message_id, response_type, faq_similarity, jev_result, "
                        + "llm_call_count, input_tokens, output_tokens, embedding_tokens, jev_metrics, model_usage, "
                        + "latency_ms, status, created_at, error_code) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), CAST(? AS jsonb), ?, ?, ?, ?)",
                seed.requestId, seed.userMessageId, seed.responseType, seed.faqSimilarity, seed.jevResult,
                seed.llmCallCount, seed.inputTokens, seed.outputTokens, seed.embeddingTokens, seed.jevMetrics,
                seed.modelUsage, seed.latencyMs, seed.status, OffsetDateTime.ofInstant(seed.createdAt, ZoneOffset.UTC),
                seed.errorCode);
        return seed.requestId;
    }

    private record MvcBody(String text, JsonNode data) {
    }

    /** chat_metrics 한 행의 시드. 값을 안 정하면 NULL 이거나 0 이다. */
    private static final class Seed {

        private final UUID requestId = UUID.randomUUID();
        private final Instant createdAt;
        private final String status;
        private String responseType;
        private Double faqSimilarity;
        private String jevResult;
        private int llmCallCount;
        private Long inputTokens;
        private Long outputTokens;
        private Long embeddingTokens;
        private String jevMetrics;
        private String modelUsage;
        private Long latencyMs;
        private Long userMessageId;
        private String errorCode;

        private Seed(Instant createdAt, String status) {
            this.createdAt = createdAt;
            this.status = status;
        }

        Seed type(String value) {
            this.responseType = value;
            return this;
        }

        Seed calls(int value) {
            this.llmCallCount = value;
            return this;
        }

        Seed tokens(Long input, Long output) {
            this.inputTokens = input;
            this.outputTokens = output;
            return this;
        }

        Seed embedding(Long value) {
            this.embeddingTokens = value;
            return this;
        }

        Seed latency(Long value) {
            this.latencyMs = value;
            return this;
        }

        Seed faq(Double value) {
            this.faqSimilarity = value;
            return this;
        }

        Seed jev(String value) {
            this.jevResult = value;
            return this;
        }

        Seed usage(String value) {
            this.modelUsage = value;
            return this;
        }

        Seed jevMetrics(String value) {
            this.jevMetrics = value;
            return this;
        }

        Seed message(Long value) {
            this.userMessageId = value;
            return this;
        }

        Seed errorCode(String value) {
            this.errorCode = value;
            return this;
        }
    }
}
