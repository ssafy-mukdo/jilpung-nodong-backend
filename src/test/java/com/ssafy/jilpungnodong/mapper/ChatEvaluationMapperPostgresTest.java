package com.ssafy.jilpungnodong.mapper;

import com.ssafy.jilpungnodong.entity.ChatEvaluation;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(properties = {
        "spring.datasource.url=${AUTH_TEST_DB_URL}",
        "spring.datasource.username=${AUTH_TEST_DB_USERNAME:jilpung}",
        "spring.datasource.password=${AUTH_TEST_DB_PASSWORD:}",
        "spring.sql.init.mode=always",
        "spring.sql.init.schema-locations=classpath:db/schema.sql"
})
@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql:.*")
@Transactional
class ChatEvaluationMapperPostgresTest {
    private static final Instant CREATED_AT = Instant.parse("2026-12-22T03:00:00.123456Z");
    private static final String BASELINE = """
            {"status":"SUCCESS","responseType":"LLM","answer":"답변","sources":[],"inputTokens":null}
            """;
    private static final String OPTIMIZED = """
            {"status":"FAILED","responseType":null,"answer":null,"sources":[],"errorCode":"AI_UNAVAILABLE"}
            """;

    @Autowired ChatEvaluationMapper evaluations;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    @Test
    void persistsBothJsonResultsAndOnlyFindsTheOwnersEvaluation() {
        long memberId = insertAdmin();
        long otherMemberId = insertAdmin();
        UUID id = UUID.randomUUID();

        assertThat(evaluations.insert(evaluation(id, memberId, CREATED_AT))).isEqualTo(1);

        ChatEvaluation stored = evaluations.findByIdAndMemberId(id, memberId).orElseThrow();
        assertThat(stored.evaluationId()).isEqualTo(id);
        assertThat(stored.memberId()).isEqualTo(memberId);
        assertThat(stored.createdAt()).isEqualTo(CREATED_AT);
        assertThat(stored.question()).isEqualTo("수료증을 어디서 발급받나요?");
        assertThat(json.readTree(stored.baselineResult())).isEqualTo(json.readTree(BASELINE));
        assertThat(json.readTree(stored.optimizedResult())).isEqualTo(json.readTree(OPTIMIZED));
        assertThat(evaluations.findByIdAndMemberId(id, otherMemberId)).isEmpty();
    }

    @Test
    void pagesByTimeAndUuidWithoutIncludingAnotherOwnersRows() {
        long memberId = insertAdmin();
        long otherMemberId = insertAdmin();
        UUID newer = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID upperTie = UUID.fromString("a0000000-0000-0000-0000-000000000001");
        UUID lowerTie = UUID.fromString("70000000-0000-0000-0000-000000000001");
        UUID older = UUID.fromString("f0000000-0000-0000-0000-000000000001");
        evaluations.insert(evaluation(lowerTie, memberId, CREATED_AT));
        evaluations.insert(evaluation(older, memberId, CREATED_AT.minusSeconds(1)));
        evaluations.insert(evaluation(newer, memberId, CREATED_AT.plusSeconds(1)));
        evaluations.insert(evaluation(upperTie, memberId, CREATED_AT));
        evaluations.insert(evaluation(UUID.randomUUID(), otherMemberId, CREATED_AT.plusSeconds(2)));

        var firstPage = evaluations.findByMemberId(memberId, null, null, 2);
        assertThat(firstPage).extracting(ChatEvaluation::evaluationId).containsExactly(newer, upperTie);

        ChatEvaluation cursor = firstPage.getLast();
        assertThat(evaluations.findByMemberId(memberId, cursor.createdAt(), cursor.evaluationId(), 2))
                .extracting(ChatEvaluation::evaluationId)
                .containsExactly(lowerTie, older);
    }

    private long insertAdmin() {
        return jdbc.queryForObject("""
                INSERT INTO member (email, nickname, password, member_role)
                VALUES (?, '비교 검증', 'test-hash', 'ADMIN')
                RETURNING member_id
                """, Long.class, "evaluation-" + UUID.randomUUID() + "@example.com");
    }

    private ChatEvaluation evaluation(UUID id, long memberId, Instant createdAt) {
        return new ChatEvaluation(id, memberId, "수료증을 어디서 발급받나요?", BASELINE, OPTIMIZED, createdAt);
    }
}
