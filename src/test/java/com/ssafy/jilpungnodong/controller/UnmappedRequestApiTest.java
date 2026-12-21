package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 인증된 요청이 없는 경로로 가거나 허용되지 않은 메서드를 쓰면, 실제 앱 설정(리소스 핸들러 포함)에서 500 이 아니라
 * 404, 405 와 공통 오류 형식으로 끝나는지 확인한다. 리소스 핸들러가 NoResourceFoundException 을 던지는 경로는
 * standalone MockMvc 로는 재현되지 않아 전체 컨텍스트로 본다.
 */
@SpringBootTest
@AutoConfigureMockMvc
class UnmappedRequestApiTest {

    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider jwt;

    // 사용자 JWT 를 JWT 체인이 인정하도록 회원이 있는 것처럼 보이게 한다(DB 에 의존하지 않는다).
    @MockitoBean MemberMapper members;

    private String bearer() {
        when(members.findById(7L)).thenReturn(Member.create("user@example.com", "encoded", "테스트회원"));
        return "Bearer " + jwt.issue(7L, 0).accessToken();
    }

    @Test
    @DisplayName("인증된 GET 이 없는 경로로 가면 500 이 아니라 404 NOT_FOUND JSON 이다")
    void unknownPathIsNotFound() throws Exception {
        mvc.perform(get("/api/v1/none").header("Authorization", bearer()))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("NOT_FOUND"))
                .andExpect(jsonPath("$.message").value("요청한 경로를 찾을 수 없습니다"));
    }

    @Test
    @DisplayName("인증된 PUT 이 허용되지 않은 경로로 가면 500 이 아니라 405 METHOD_NOT_ALLOWED JSON 이고 Allow 헤더가 붙는다")
    void unsupportedMethodIsMethodNotAllowed() throws Exception {
        mvc.perform(put("/api/v1/chat-rooms").header("Authorization", bearer()))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(header().exists("Allow"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("METHOD_NOT_ALLOWED"))
                .andExpect(jsonPath("$.message").value("허용되지 않은 요청 방식입니다"));
    }
}
