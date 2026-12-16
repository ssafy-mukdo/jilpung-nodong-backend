package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.security.McpInternalToken;
import com.ssafy.jilpungnodong.security.McpInternalTokenFilter;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * /mcp 경로를 바꿔도(spring.ai.mcp.server.streamable-http.mcp-endpoint) 토큰 체인이 바뀐 경로 앞에 서고, 그 경로에서
 * 실제 MCP 서버가 응답하는지 확인한다. 테스트 yaml 에는 MCP 설정이 없어서 프로토콜(STREAMABLE)을 여기서 직접 준다.
 * 응답은 initialize 요청을 실제로 보내 정확한 상태 코드로 비교한다.
 */
@SpringBootTest(properties = {
        "spring.ai.mcp.server.protocol=STREAMABLE",
        "spring.ai.mcp.server.streamable-http.mcp-endpoint=/custom-mcp"
})
@AutoConfigureMockMvc
class McpCustomEndpointSecurityTest {

    private static final String INITIALIZE = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26",\
            "capabilities":{},"clientInfo":{"name":"custom-endpoint-test","version":"1"}}}""";

    @Autowired MockMvc mvc;
    @Autowired McpInternalToken token;

    private int status(String path, String tokenValue) throws Exception {
        var request = post(path)
                .contentType("application/json")
                .accept("application/json", "text/event-stream")
                .content(INITIALIZE);
        if (tokenValue != null) {
            request = request.header(McpInternalTokenFilter.HEADER, tokenValue);
        }
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("바뀐 경로에서 토큰이 없거나 틀리면 401 이다")
    void customPathWithoutToken() throws Exception {
        assertThat(status("/custom-mcp", null)).isEqualTo(401);
        assertThat(status("/custom-mcp", "wrong")).isEqualTo(401);
    }

    @Test
    @DisplayName("바뀐 경로에서 맞는 토큰이면 토큰 체인을 통과해 MCP 서버가 initialize 에 200 으로 응답한다")
    void customPathWithToken() throws Exception {
        assertThat(status("/custom-mcp", token.value())).isEqualTo(200);
    }

    @Test
    @DisplayName("옛 경로 /mcp 는 더 이상 토큰 체인이 아니라서 토큰이 있어도 JWT 체인의 401 이다")
    void oldPathIsNotTokenChain() throws Exception {
        assertThat(status("/mcp", token.value())).isEqualTo(401);
    }
}
