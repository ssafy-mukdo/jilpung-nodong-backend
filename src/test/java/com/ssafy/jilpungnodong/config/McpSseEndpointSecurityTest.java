package com.ssafy.jilpungnodong.config;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.McpInternalToken;
import com.ssafy.jilpungnodong.security.McpInternalTokenFilter;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 기본 테스트 컨텍스트(MCP 프로토콜 기본값 = SSE)에서 SSE 방식의 엔드포인트(/sse, /mcp/message)도 내부 토큰 체인이 잡는지 확인한다.
 * Streamable 전용 설정만 잡으면 프로토콜이 SSE 로 떨어졌을 때 사용자 JWT 만으로 도구 서버에 닿을 수 있다.
 *
 * "토큰 없이 401" 은 JWT 체인도 401 을 주므로 이것만으로는 어느 체인이 막았는지 구별하지 못한다. 그래서 유효한 사용자 JWT 는 있고
 * 내부 토큰만 없는 요청도 401 이어야 한다는 것을 함께 본다(JWT 체인이 받았다면 인증되어 통과한다).
 */
@SpringBootTest
@AutoConfigureMockMvc
class McpSseEndpointSecurityTest {

    private static final String MESSAGE_BODY = """
            {"jsonrpc":"2.0","id":1,"method":"ping"}""";

    @Autowired MockMvc mvc;
    @Autowired McpInternalToken token;
    @Autowired JwtTokenProvider jwt;

    // 사용자 JWT 를 JWT 체인이 인정하도록 회원이 있는 것처럼 보이게 한다(DB 에 의존하지 않는다).
    @MockitoBean MemberMapper members;

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    private String userJwt() {
        when(members.findById(7L)).thenReturn(Member.create("user@example.com", "encoded", "테스트회원"));
        return "Bearer " + jwt.issue(7L, 0).accessToken();
    }

    @Test
    @DisplayName("SSE 엔드포인트(/sse)에 토큰 없이 접속하면 401 이다")
    void sseWithoutToken() throws Exception {
        assertThat(status(get("/sse"))).isEqualTo(401);
        assertThat(status(get("/sse").header(McpInternalTokenFilter.HEADER, "wrong"))).isEqualTo(401);
    }

    @Test
    @DisplayName("SSE 메시지 엔드포인트(/mcp/message)에 토큰 없이 보내면 401 이다")
    void sseMessageWithoutToken() throws Exception {
        assertThat(status(post("/mcp/message").contentType("application/json").content(MESSAGE_BODY)))
                .isEqualTo(401);
        assertThat(status(post("/mcp/message").contentType("application/json").content(MESSAGE_BODY)
                .header(McpInternalTokenFilter.HEADER, "wrong"))).isEqualTo(401);
    }

    @Test
    @DisplayName("유효한 사용자 JWT 가 있어도 내부 토큰이 없으면 /sse, /mcp/message, /mcp 모두 401 이다")
    void userJwtWithoutInternalToken() throws Exception {
        String bearer = userJwt();

        // 이 JWT 가 JWT 체인에서는 유효하다는 것을 먼저 확인한다(401 이 아니면 인증된 것). 아니면 아래 401 은 의미가 없다.
        assertThat(status(get("/api/v1/members/me").header("Authorization", bearer))).isNotEqualTo(401);

        assertThat(status(get("/sse").header("Authorization", bearer))).isEqualTo(401);
        assertThat(status(post("/mcp/message").contentType("application/json").content(MESSAGE_BODY)
                .header("Authorization", bearer))).isEqualTo(401);
        assertThat(status(post("/mcp").contentType("application/json").content(MESSAGE_BODY)
                .header("Authorization", bearer))).isEqualTo(401);
    }

    @Test
    @DisplayName("맞는 내부 토큰이면 /mcp/message 가 토큰 체인을 통과해 MCP 서버가 세션 ID 없음으로 400 을 준다")
    void sseMessageWithToken() throws Exception {
        assertThat(status(post("/mcp/message").contentType("application/json").content(MESSAGE_BODY)
                .header(McpInternalTokenFilter.HEADER, token.value()))).isEqualTo(400);
    }
}
