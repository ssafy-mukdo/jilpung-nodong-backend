package com.ssafy.jilpungnodong.mapper;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@EnabledIfEnvironmentVariable(named = "AUTH_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class MemberSchemaMigrationTest {

    @Test
    @DisplayName("role 컬럼 변경 후 회원·토큰·기본값·권한 제약이 유지된다")
    void preservesExistingDataAndConstraints() throws Exception {
        String url = System.getenv("AUTH_TEST_DB_URL");
        String username = System.getenv().getOrDefault("AUTH_TEST_DB_USERNAME", "auth_test");
        String password = System.getenv().getOrDefault("AUTH_TEST_DB_PASSWORD", "");
        String schema = "auth_migration_" + UUID.randomUUID().toString().replace("-", "");

        try (Connection connection = DriverManager.getConnection(url, username, password)) {
            connection.setAutoCommit(false);

            try (Statement statement = connection.createStatement()) {
                statement.execute("CREATE SCHEMA " + schema);
                statement.execute("SET LOCAL search_path TO " + schema + ", public");

                String legacySchema = new ClassPathResource("db/schema.sql")
                        .getContentAsString(StandardCharsets.UTF_8)
                        .replace("member_role", "role");
                ScriptUtils.executeSqlScript(
                        connection,
                        new ByteArrayResource(legacySchema.getBytes(StandardCharsets.UTF_8))
                );

                statement.executeUpdate("""
                        INSERT INTO member (email, password, role, nickname)
                        VALUES ('legacy@example.com', 'test-hash', 'ADMIN', '기존회원')
                        """);
                statement.executeUpdate("""
                        INSERT INTO refresh_token (member_id, token_hash, expires_at)
                        SELECT member_id, 'legacy-token-hash', CURRENT_TIMESTAMP + INTERVAL '1 day'
                        FROM member WHERE email = 'legacy@example.com'
                        """);

                ScriptUtils.executeSqlScript(
                        connection,
                        new ClassPathResource("db/migrations/001_rename_member_role.sql")
                );

                try (ResultSet result = statement.executeQuery("""
                        SELECT m.email, m.member_role, t.token_hash
                        FROM member m JOIN refresh_token t ON t.member_id = m.member_id
                        """)) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getString("email")).isEqualTo("legacy@example.com");
                    assertThat(result.getString("member_role")).isEqualTo("ADMIN");
                    assertThat(result.getString("token_hash")).isEqualTo("legacy-token-hash");
                    assertThat(result.next()).isFalse();
                }

                statement.executeUpdate("""
                        INSERT INTO member (email, password, nickname)
                        VALUES ('default@example.com', 'test-hash', '기본회원')
                        """);

                try (ResultSet result = statement.executeQuery("""
                        SELECT member_role FROM member WHERE email = 'default@example.com'
                        """)) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getString("member_role")).isEqualTo("USER");
                }

                assertThatThrownBy(() -> statement.executeUpdate("""
                        UPDATE member SET member_role = 'INVALID' WHERE email = 'legacy@example.com'
                        """))
                        .isInstanceOfSatisfying(SQLException.class,
                                exception -> assertThat(exception.getSQLState()).isEqualTo("23514"));
            } finally {
                connection.rollback();
            }
        }
    }
}
