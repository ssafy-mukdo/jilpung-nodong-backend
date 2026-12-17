package com.ssafy.jilpungnodong.security;

import java.net.URI;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

class McpSelfEndpointMatcherTest {

    private final McpSelfEndpointMatcher self = new McpSelfEndpointMatcher("http://localhost:8080", "/mcp");

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost:8080/mcp",
            "http://localhost:8080/mcp/",
            "http://localhost:8080/mcp/sub",
            "HTTP://LOCALHOST:8080/mcp",
            "http://localhost:8080/a/../mcp"
    })
    @DisplayName("스킴, 호스트, 포트가 같고 경로가 엔드포인트이거나 그 하위(/ 경계)면 자기 자신이다(대소문자와 .. 는 정규화한다)")
    void sameOriginAndPath(String endpoint) {
        assertThat(self.isSelf(URI.create(endpoint))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost:8080",
            "http://localhost:8080/",
            "http://localhost:8080/api/v1/members/me",
            "http://localhost:8080/mcpx",
            "http://localhost:8080/mcp-other",
            "http://localhost:8080/other/mcp",
            "http://localhost:8080/mcp/../api"
    })
    @DisplayName("origin 이 같아도 경로가 엔드포인트 아래가 아니면 자기 자신이 아니다(토큰을 붙이지 않는다)")
    void samePortOtherPath(String endpoint) {
        assertThat(self.isSelf(URI.create(endpoint))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost:9090/mcp",
            "http://example.com:8080/mcp",
            "http://127.0.0.1:8080/mcp",
            "https://localhost:8080/mcp",
            "http://localhost/mcp",
            "http://localhost:8080.evil.com/mcp",
            "http://localhost.evil.com:8080/mcp",
            "ftp://localhost:8080/mcp",
            "/mcp",
            "mcp"
    })
    @DisplayName("스킴, 호스트, 포트 중 하나라도 다르거나 절대 주소가 아니면 자기 자신이 아니다")
    void differentOrigin(String endpoint) {
        assertThat(self.isSelf(URI.create(endpoint))).isFalse();
    }

    @Test
    @DisplayName("null 주소는 자기 자신이 아니다")
    void nullEndpoint() {
        assertThat(self.isSelf(null)).isFalse();
    }

    @Test
    @DisplayName("기본 포트(80/443)는 생략해도 같은 주소로 본다")
    void defaultPorts() {
        McpSelfEndpointMatcher http = new McpSelfEndpointMatcher("http://app.internal", "/mcp");
        McpSelfEndpointMatcher https = new McpSelfEndpointMatcher("https://app.internal", "/mcp");

        assertThat(http.isSelf(URI.create("http://app.internal:80/mcp"))).isTrue();
        assertThat(http.isSelf(URI.create("https://app.internal/mcp"))).isFalse();
        assertThat(https.isSelf(URI.create("https://app.internal:443/mcp"))).isTrue();
        assertThat(https.isSelf(URI.create("http://app.internal/mcp"))).isFalse();
    }

    @Test
    @DisplayName("컨텍스트 경로가 있으면 엔드포인트는 /app/mcp 전체이고, 경로 구간 단위로 비교한다")
    void contextPathEndpoint() {
        McpSelfEndpointMatcher withContext = new McpSelfEndpointMatcher("http://localhost:8080", "/app/mcp");

        assertThat(withContext.isSelf(URI.create("http://localhost:8080/app/mcp"))).isTrue();
        assertThat(withContext.isSelf(URI.create("http://localhost:8080/app/mcp/sub"))).isTrue();
        // 컨텍스트 경로를 빠뜨린 /mcp 나 컨텍스트 경로만 있는 /app 은 자기 엔드포인트가 아니다.
        assertThat(withContext.isSelf(URI.create("http://localhost:8080/mcp"))).isFalse();
        assertThat(withContext.isSelf(URI.create("http://localhost:8080/app"))).isFalse();
        assertThat(withContext.isSelf(URI.create("http://localhost:8080/app/"))).isFalse();
        assertThat(withContext.isSelf(URI.create("http://localhost:8080/app/mcpx"))).isFalse();
        assertThat(withContext.isSelf(URI.create("http://localhost:8080/application/mcp"))).isFalse();
        assertThat(withContext.isSelf(URI.create("http://localhost:8080/app/../mcp"))).isFalse();
    }

    @Test
    @DisplayName("엔드포인트가 상대 경로로 이어 붙는 경우도 mcp-core 처럼 origin.resolve(endpoint) 로 합친다")
    void endpointIsResolvedAgainstOrigin() {
        // origin 의 경로는 root-relative 엔드포인트가 덮어쓴다(mcp-core 의 Utils.resolveUri 와 같은 규칙).
        McpSelfEndpointMatcher viaPathOrigin = new McpSelfEndpointMatcher("http://localhost:8080/ignored", "/app/mcp");

        assertThat(viaPathOrigin.isSelf(URI.create("http://localhost:8080/app/mcp"))).isTrue();
        assertThat(viaPathOrigin.isSelf(URI.create("http://localhost:8080/ignored/app/mcp"))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost:8080/mcp/%2e%2e/api",
            "http://localhost:8080/mcp/%2E%2E/api",
            "http://localhost:8080/mcp%2fx",
            "http://localhost:8080/mcp%2Fx",
            "http://localhost:8080/mcp/..%5capi",
            "http://localhost:8080/mcp/%5Capi",
            "http://localhost:8080/%2e/mcp"
    })
    @DisplayName("경로에 인코딩된 점/슬래시(%2e, %2f, %5c; 대소문자 무관)가 있으면 자기 자신으로 보지 않는다")
    void encodedPathTricks(String endpoint) {
        assertThat(self.isSelf(URI.create(endpoint))).isFalse();
    }

    @Test
    @DisplayName("쿼리나 프래그먼트의 인코딩은 경로 판단에 영향을 주지 않는다")
    void encodedQueryIsNotPath() {
        assertThat(self.isSelf(URI.create("http://localhost:8080/mcp?next=%2e%2e%2f"))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "/", "//", "/ "})
    @DisplayName("엔드포인트가 비었거나 / 뿐이면 모든 경로가 자기 자신이 되어 버리므로 어떤 주소도 자기 자신이 아니다")
    void rootOrBlankEndpoint(String endpoint) {
        McpSelfEndpointMatcher root = new McpSelfEndpointMatcher("http://localhost:8080", endpoint);

        assertThat(root.isSelf(URI.create("http://localhost:8080/mcp"))).isFalse();
        assertThat(root.isSelf(URI.create("http://localhost:8080/"))).isFalse();
        assertThat(root.isSelf(URI.create("http://localhost:8080/api/v1/members/me"))).isFalse();
    }

    @Test
    @DisplayName("엔드포인트가 null 이면 어떤 주소도 자기 자신이 아니다")
    void nullEndpointPath() {
        assertThat(new McpSelfEndpointMatcher("http://localhost:8080", null)
                .isSelf(URI.create("http://localhost:8080/mcp"))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "not a url", "localhost:8080", "/mcp", "ftp://localhost:8080"})
    @DisplayName("접속 주소가 비었거나 http/https 절대 주소가 아니면 어떤 주소에도 false 다")
    void unsetOrInvalidOrigin(String origin) {
        McpSelfEndpointMatcher unset = new McpSelfEndpointMatcher(origin, "/mcp");

        assertThat(unset.isSelf(URI.create("http://localhost:8080/mcp"))).isFalse();
        assertThat(new McpSelfEndpointMatcher(null, "/mcp").isSelf(URI.create("http://localhost:8080/mcp"))).isFalse();
    }
}
