package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsResult;
import com.ssafy.jilpungnodong.dto.metrics.LlmUsageSummary;
import com.ssafy.jilpungnodong.entity.MetricsStatus;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 실제 PostgreSQL 에 chat_metrics 를 쓰고 읽는다. 다른 테스트가 같은 DB 에 남긴 행이 있을 수 있어 요청마다 새 UUID 로
 * 행을 찾고, 테이블이 비어 있다고 가정하지 않는다.
 */
@SpringBootTest(properties = {
        "spring.datasource.url=${AUTH_TEST_DB_URL}",
        "spring.datasource.username=${AUTH_TEST_DB_USERNAME:jilpung}",
        "spring.datasource.password=${AUTH_TEST_DB_PASSWORD:}",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema.sql"
})
@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class ChatMetricsServicePostgresTest {

    @Autowired ChatMetricsService metrics;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    private String email;
    private long userMessageId;
    private UUID requestId;
    /** DB 기본값(현재 시각)과 확실히 다르게 한 시간 전으로 둔다. 어느 쿼리든 이 값이 그대로 저장되는지 본다. */
    private Instant createdAt;

    @BeforeEach
    void setUp() {
        createdAt = Instant.now().minus(Duration.ofHours(1)).truncatedTo(ChronoUnit.MICROS);
        email = "metrics-" + UUID.randomUUID() + "@example.com";
        long memberId = jdbc.queryForObject(
                "INSERT INTO member (email, password, nickname) VALUES (?, 'test-hash', ?) RETURNING member_id",
                Long.class, email, "지표" + UUID.randomUUID().toString().substring(0, 8));
        long roomId = jdbc.queryForObject(
                "INSERT INTO chat_room (member_id, title) VALUES (?, '지표 테스트') RETURNING room_id",
                Long.class, memberId);
        userMessageId = jdbc.queryForObject(
                "INSERT INTO chat_message (room_id, message_role, content) VALUES (?, 'USER', '질문') "
                        + "RETURNING message_id",
                Long.class, roomId);
        requestId = UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        jdbc.update("DELETE FROM chat_metrics WHERE request_id = ?", requestId);
        jdbc.update("DELETE FROM member WHERE email = ?", email);
    }

    @Test
    @DisplayName("start 는 RUNNING 행을 넣고 결과 컬럼은 비워 두며 created_at 은 넘긴 접수 시각이다")
    void startInsertsRunningRow() {
        metrics.start(requestId, userMessageId, createdAt);

        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("RUNNING");
        assertThat(row.get("user_message_id")).isEqualTo(userMessageId);
        assertThat(row.get("llm_call_count")).isEqualTo(0);
        assertThat(row.get("response_type")).isNull();
        assertThat(row.get("input_tokens")).isNull();
        assertThat(row.get("output_tokens")).isNull();
        assertThat(row.get("model_usage")).isNull();
        assertThat(row.get("latency_ms")).isNull();
        assertThat(storedCreatedAt()).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("start 뒤 finish 는 같은 행을 결과로 갱신한다")
    void finishUpdatesRunningRow() {
        metrics.start(requestId, userMessageId, createdAt);

        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
        LlmUsageFixtures.reported(ledger, "gpt-test", 20, 7);
        metrics.finish(requestId, userMessageId, result(MetricsStatus.SUCCESS, ledger, 1234));

        assertThat(count()).isEqualTo(1);
        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("SUCCESS");
        assertThat(row.get("response_type")).isEqualTo("LLM");
        assertThat(row.get("llm_call_count")).isEqualTo(2);
        assertThat(row.get("input_tokens")).isEqualTo(28L);
        assertThat(row.get("output_tokens")).isEqualTo(12L);
        assertThat(row.get("latency_ms")).isEqualTo(1234L);
        assertThat(row.get("user_message_id")).isEqualTo(userMessageId);
        assertThat(row.get("faq_similarity")).isNull();
        assertThat(row.get("jev_result")).isNull();
        assertThat(row.get("embedding_tokens")).isNull();
        assertThat(row.get("jev_metrics")).isNull();
        assertThat(row.get("error_code")).isNull();
        assertThat(storedCreatedAt()).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("start 뒤 finish 는 결과에 실린 오류 코드를 error_code 로 갱신한다")
    void finishStoresErrorCodeOnRunningRow() {
        metrics.start(requestId, userMessageId, createdAt);

        metrics.finish(requestId, userMessageId,
                result(MetricsStatus.FAILED, new LlmUsageLedger(), 5).withErrorCode("TOOL_UNAVAILABLE"));

        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("error_code")).isEqualTo("TOOL_UNAVAILABLE");
    }

    @Test
    @DisplayName("start 없이 finish 해도 새로 넣는 행에 오류 코드가 남는다")
    void finishWithoutStartStoresErrorCode() {
        metrics.finish(requestId, userMessageId,
                result(MetricsStatus.FAILED, new LlmUsageLedger(), 5).withErrorCode("AI_UNAVAILABLE"));

        assertThat(count()).isEqualTo(1);
        assertThat(row().get("error_code")).isEqualTo("AI_UNAVAILABLE");
    }

    @Test
    @DisplayName("model_usage 는 JSONB 로 저장되고 호출별 값을 꺼낼 수 있다")
    void storesModelUsageAsJsonb() {
        metrics.start(requestId, userMessageId, createdAt);

        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
        LlmUsageFixtures.reported(ledger, "gpt-test", 20, 7);
        metrics.finish(requestId, userMessageId, result(MetricsStatus.SUCCESS, ledger, 10));

        assertThat(jdbc.queryForObject(
                "SELECT jsonb_typeof(model_usage) FROM chat_metrics WHERE request_id = ?", String.class, requestId))
                .isEqualTo("object");
        assertThat(jdbc.queryForObject(
                "SELECT jsonb_array_length(model_usage -> 'calls') FROM chat_metrics WHERE request_id = ?",
                Integer.class, requestId))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject(
                "SELECT model_usage -> 'calls' -> 1 ->> 'inputTokens' FROM chat_metrics WHERE request_id = ?",
                String.class, requestId))
                .isEqualTo("20");
        assertThat(jdbc.queryForObject(
                "SELECT model_usage -> 'calls' -> 0 ->> 'model' FROM chat_metrics WHERE request_id = ?",
                String.class, requestId))
                .isEqualTo("gpt-test");
    }

    @Test
    @DisplayName("사용량을 보고하지 않은 호출이 있으면 토큰은 0 이 아니라 NULL 로 저장되고 model_usage 에 null 이 남는다")
    void storesNullTokensWhenUsageIsMissing() {
        metrics.start(requestId, userMessageId, createdAt);

        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
        LlmUsageFixtures.started(ledger);
        metrics.finish(requestId, userMessageId, result(MetricsStatus.FAILED, ledger, 10));

        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("llm_call_count")).isEqualTo(2);
        assertThat(row.get("input_tokens")).isNull();
        assertThat(row.get("output_tokens")).isNull();
        assertThat(jdbc.queryForObject(
                "SELECT model_usage::text FROM chat_metrics WHERE request_id = ?", String.class, requestId))
                .contains("null");
        assertThat(jdbc.queryForObject(
                "SELECT model_usage -> 'calls' -> 1 ->> 'inputTokens' FROM chat_metrics WHERE request_id = ?",
                String.class, requestId))
                .isNull();
        assertThat(jdbc.queryForObject(
                "SELECT jsonb_typeof(model_usage -> 'calls' -> 1 -> 'inputTokens') FROM chat_metrics "
                        + "WHERE request_id = ?",
                String.class, requestId))
                .isEqualTo("null");
    }

    @Test
    @DisplayName("모델을 한 번도 부르지 않고 끝난 요청은 호출 수 0, 응답 종류와 토큰은 NULL 이다")
    void storesZeroCallRequestWithoutResponseType() {
        metrics.start(requestId, userMessageId, createdAt);

        metrics.finish(requestId, userMessageId, result(MetricsStatus.FAILED, new LlmUsageLedger(), 5));

        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(row.get("llm_call_count")).isEqualTo(0);
        assertThat(row.get("response_type")).isNull();
        assertThat(row.get("input_tokens")).isNull();
        assertThat(row.get("output_tokens")).isNull();
        assertThat(jdbc.queryForObject(
                "SELECT model_usage::text FROM chat_metrics WHERE request_id = ?", String.class, requestId))
                .isEqualTo("{\"calls\": []}");
    }

    @Test
    @DisplayName("start 없이 finish 하면 끝난 행을 새로 넣고 created_at 은 결과에 실린 접수 시각이다")
    void finishWithoutStartInsertsRow() {
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 3, 4);

        metrics.finish(requestId, userMessageId, result(MetricsStatus.CANCELLED, ledger, 77));

        assertThat(count()).isEqualTo(1);
        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("CANCELLED");
        assertThat(row.get("user_message_id")).isEqualTo(userMessageId);
        assertThat(row.get("input_tokens")).isEqualTo(3L);
        assertThat(row.get("output_tokens")).isEqualTo(4L);
        assertThat(row.get("latency_ms")).isEqualTo(77L);
        assertThat(storedCreatedAt()).isEqualTo(createdAt);
    }

    @Test
    @DisplayName("질문 메시지가 없어도 finish 는 user_message_id 를 NULL 로 두고 행을 넣는다")
    void finishWithMissingMessageStoresNullReference() {
        metrics.finish(requestId, Long.MAX_VALUE, result(MetricsStatus.SUCCESS, new LlmUsageLedger(), 1));

        assertThat(count()).isEqualTo(1);
        assertThat(row().get("user_message_id")).isNull();
        assertThat(row().get("status")).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("이미 끝난 행은 두 번째 finish 로 덮어쓰지 않고 새 행도 만들지 않는다")
    void finishDoesNotOverwriteFinishedRow() {
        metrics.start(requestId, userMessageId, createdAt);

        LlmUsageLedger first = new LlmUsageLedger();
        LlmUsageFixtures.reported(first, "gpt-test", 8, 5);
        metrics.finish(requestId, userMessageId, result(MetricsStatus.SUCCESS, first, 100));

        LlmUsageLedger second = new LlmUsageLedger();
        LlmUsageFixtures.reported(second, "gpt-other", 99, 99);
        metrics.finish(requestId, userMessageId, result(MetricsStatus.FAILED, second, 999));

        assertThat(count()).isEqualTo(1);
        Map<String, Object> row = row();
        assertThat(row.get("status")).isEqualTo("SUCCESS");
        assertThat(row.get("input_tokens")).isEqualTo(8L);
        assertThat(row.get("output_tokens")).isEqualTo(5L);
        assertThat(row.get("latency_ms")).isEqualTo(100L);
    }

    @Test
    @DisplayName("같은 요청을 두 번 start 해도 예외 없이 행은 하나다")
    void startTwiceKeepsSingleRow() {
        metrics.start(requestId, userMessageId, createdAt);

        assertThatCode(() -> metrics.start(requestId, userMessageId, createdAt)).doesNotThrowAnyException();

        assertThat(count()).isEqualTo(1);
    }

    @Test
    @DisplayName("저장이 제약에 걸려 실패해도 finish 는 예외를 던지지 않고 RUNNING 행이 그대로 남는다")
    void finishSwallowsConstraintViolationOnUpdate() {
        metrics.start(requestId, userMessageId, createdAt);
        ChatMetricsResult invalid = new ChatMetricsResult(
                MetricsStatus.SUCCESS, null, null, null, -1, null, null, null, null, null, 1, createdAt, null);

        assertThatCode(() -> metrics.finish(requestId, userMessageId, invalid)).doesNotThrowAnyException();

        assertThat(row().get("status")).isEqualTo("RUNNING");
    }

    @Test
    @DisplayName("행을 새로 넣다가 제약에 걸려도 finish 는 예외를 던지지 않는다")
    void finishSwallowsConstraintViolationOnInsert() {
        ChatMetricsResult invalid = new ChatMetricsResult(
                MetricsStatus.SUCCESS, null, null, null, -1, null, null, null, null, null, 1, createdAt, null);

        assertThatCode(() -> metrics.finish(requestId, userMessageId, invalid)).doesNotThrowAnyException();

        assertThat(count()).isEqualTo(0);
    }

    @Test
    @DisplayName("질문 메시지를 지워도 지표 행은 남고 user_message_id 만 NULL 이 된다")
    void keepsMetricsWhenQuestionMessageDeleted() {
        metrics.start(requestId, userMessageId, createdAt);
        metrics.finish(requestId, userMessageId, result(MetricsStatus.SUCCESS, new LlmUsageLedger(), 1));

        jdbc.update("DELETE FROM chat_message WHERE message_id = ?", userMessageId);

        assertThat(count()).isEqualTo(1);
        assertThat(row().get("user_message_id")).isNull();
        assertThat(row().get("status")).isEqualTo("SUCCESS");
    }

    @Test
    @DisplayName("status 와 response_type 에는 허용된 값만 들어간다")
    void rejectsValuesOutsideCheckConstraints() {
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO chat_metrics (request_id, status) VALUES (?, 'DONE')", requestId))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO chat_metrics (request_id, status, response_type) VALUES (?, 'SUCCESS', 'MCP')",
                requestId))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    private ChatMetricsResult result(MetricsStatus status, LlmUsageLedger ledger, long latencyMs) {
        LlmUsageSummary summary = LlmUsageSummary.of(ledger.snapshot());
        return ChatMetricsResult.ofLlm(status, summary, modelUsageJson(summary), latencyMs, createdAt);
    }

    private String modelUsageJson(LlmUsageSummary summary) {
        return json.writeValueAsString(Map.of("calls", summary.calls()));
    }

    private Map<String, Object> row() {
        List<Map<String, Object>> rows =
                jdbc.queryForList("SELECT * FROM chat_metrics WHERE request_id = ?", requestId);
        assertThat(rows).hasSize(1);
        return rows.get(0);
    }

    private Instant storedCreatedAt() {
        return jdbc.queryForObject(
                "SELECT created_at FROM chat_metrics WHERE request_id = ?", Timestamp.class, requestId).toInstant();
    }

    private int count() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM chat_metrics WHERE request_id = ?", Integer.class, requestId);
    }
}
