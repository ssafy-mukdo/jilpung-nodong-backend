package com.ssafy.jilpungnodong.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class McpInternalTokenTest {

    @Test
    @DisplayName("설정한 값과 같은 값만 통과한다")
    void matchesConfiguredValue() {
        McpInternalToken token = new McpInternalToken("shared-secret");

        assertThat(token.generated()).isFalse();
        assertThat(token.value()).isEqualTo("shared-secret");
        assertThat(token.matches("shared-secret")).isTrue();
        assertThat(token.matches("shared-secret ")).isFalse();
        assertThat(token.matches("SHARED-SECRET")).isFalse();
        assertThat(token.matches("")).isFalse();
        assertThat(token.matches(null)).isFalse();
    }

    @Test
    @DisplayName("설정값이 비어 있으면 무작위 토큰을 만들고, 그 토큰만 통과한다(fail closed)")
    void generatesWhenBlank() {
        for (String blank : new String[] {null, "", "   "}) {
            McpInternalToken token = new McpInternalToken(blank);

            assertThat(token.generated()).isTrue();
            assertThat(token.value()).isNotBlank().hasSizeGreaterThanOrEqualTo(32);
            assertThat(token.matches(token.value())).isTrue();
            assertThat(token.matches(blank)).isFalse();
        }
    }

    @Test
    @DisplayName("무작위 토큰은 인스턴스마다 다르다")
    void generatedTokensDiffer() {
        assertThat(new McpInternalToken("").value()).isNotEqualTo(new McpInternalToken("").value());
    }

    @Test
    @DisplayName("toString 에 토큰 값이 드러나지 않는다")
    void toStringIsRedacted() {
        McpInternalToken token = new McpInternalToken("shared-secret");

        assertThat(token.toString()).doesNotContain("shared-secret").contains("REDACTED");
    }
}
