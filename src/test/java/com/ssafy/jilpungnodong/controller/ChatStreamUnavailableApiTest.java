package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;
import com.ssafy.jilpungnodong.service.ChatMessageService;
import com.ssafy.jilpungnodong.service.ChatMetricsService;
import com.ssafy.jilpungnodong.service.McpChatService;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * MCP 클라이언트를 끄면 McpChatService 빈이 없다. 이때 채팅 POST 는 질문을 저장하기 전에 503 AI_UNAVAILABLE JSON 으로
 * 끝나야 한다(스트림을 열지도, 질문 행이나 지표 행을 남기지도 않는다).
 */
@SpringBootTest(properties = {
        "spring.ai.mcp.client.enabled=false",
        "app.chat.answer-mode=baseline"
})
@AutoConfigureMockMvc
class ChatStreamUnavailableApiTest {

    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider jwt;
    @Autowired ApplicationContext context;

    @MockitoBean MemberMapper members;
    @MockitoBean ChatMessageService chatMessages;
    @MockitoBean ChatMetricsService metrics;

    @Test
    @DisplayName("McpChatService 빈이 없으면 503 AI_UNAVAILABLE JSON 이고 질문을 저장하지 않는다")
    void answersServiceUnavailableWithoutSavingQuestion() throws Exception {
        assertThat(context.getBeansOfType(McpChatService.class)).isEmpty();
        when(members.findById(7L)).thenReturn(Member.create("user@example.com", "encoded", "테스트회원"));

        mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", 1L)
                        .header("Authorization", "Bearer " + jwt.issue(7L, 0).accessToken())
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"연차 수당은 어떻게 계산하나요?\"}"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value("AI_UNAVAILABLE"));

        verify(chatMessages).validateRoomAccess(7L, 1L);
        verifyNoMoreInteractions(chatMessages);
        verifyNoInteractions(metrics);
    }

    @ParameterizedTest
    @EnumSource(
            value = ErrorCode.class, names = {"CHAT_ROOM_FORBIDDEN", "CHAT_ROOM_NOT_FOUND"})
    void checksRoomAccessEvenWhenMcpIsUnavailable(ErrorCode error) throws Exception {
        when(members.findById(7L)).thenReturn(Member.create("user@example.com", "encoded", "테스트회원"));
        doThrow(new BusinessException(error)).when(chatMessages).validateRoomAccess(7L, 1L);

        mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", 1L)
                        .header("Authorization", "Bearer " + jwt.issue(7L, 0).accessToken())
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"질문\"}"))
                .andExpect(status().is(error == ErrorCode.CHAT_ROOM_FORBIDDEN ? 403 : 404))
                .andExpect(jsonPath("$.errorCode").value(error.name()));

        verify(chatMessages).validateRoomAccess(7L, 1L);
        verifyNoMoreInteractions(chatMessages);
        verifyNoInteractions(metrics);
    }

    @Test
    @DisplayName("빈이 없어도 요청 검증이 먼저라서 빈 질문은 503 이 아니라 400 이다")
    void validationComesBeforeAvailabilityCheck() throws Exception {
        when(members.findById(7L)).thenReturn(Member.create("user@example.com", "encoded", "테스트회원"));

        mvc.perform(post("/api/v1/chat-rooms/{roomId}/messages", 1L)
                        .header("Authorization", "Bearer " + jwt.issue(7L, 0).accessToken())
                        .accept(MediaType.TEXT_EVENT_STREAM)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"content\":\"  \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        verifyNoInteractions(chatMessages, metrics);
    }
}
