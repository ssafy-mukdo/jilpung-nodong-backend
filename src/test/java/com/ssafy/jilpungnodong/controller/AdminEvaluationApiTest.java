package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.chat.ChatSource;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult;
import com.ssafy.jilpungnodong.entity.ChatEvaluation;
import com.ssafy.jilpungnodong.entity.ChatRoom;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.entity.MemberRole;
import com.ssafy.jilpungnodong.mapper.ChatEvaluationMapper;
import com.ssafy.jilpungnodong.mapper.ChatRoomMapper;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;
import com.ssafy.jilpungnodong.service.EvaluationRunner;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AdminEvaluationApiTest {

    private static final String HISTORY = "/api/v1/admin/evaluations";
    private static final String COMPARE = HISTORY + "/compare";
    private static final String VALID_QUESTION = """
            {"roomId":25,"content":"  수료증은 어디서 발급받나요?  "}
            """;

    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider tokens;
    @Autowired ObjectMapper json;
    @MockitoBean MemberMapper members;
    @MockitoBean ChatRoomMapper rooms;
    @MockitoBean ChatEvaluationMapper evaluations;
    @MockitoBean EvaluationRunner runner;

    private String adminToken;

    @BeforeEach
    void setUp() {
        adminToken = token(11L, MemberRole.ADMIN);
    }

    @Test
    void requiresAuthenticationAndAdminRole() throws Exception {
        String userToken = token(22L, MemberRole.USER);
        String detail = HISTORY + "/f8d910c2-d326-43b9-82a3-456bbf2d2917";

        mvc.perform(post(COMPARE)).andExpect(status().isUnauthorized());
        mvc.perform(get(HISTORY)).andExpect(status().isUnauthorized());
        mvc.perform(get(detail)).andExpect(status().isUnauthorized());
        mvc.perform(post(COMPARE).header("Authorization", userToken)).andExpect(status().isForbidden());
        mvc.perform(get(HISTORY).header("Authorization", userToken)).andExpect(status().isForbidden());
        mvc.perform(get(detail).header("Authorization", userToken)).andExpect(status().isForbidden());

        verifyNoInteractions(rooms, evaluations, runner);
    }

    @Test
    void validatesTheRequestBeforeAccessingTheRoomOrRunner() throws Exception {
        for (String roomId : List.of("null", "0", "1.5", "\"25\"", "9223372036854775808")) {
            mvc.perform(post(COMPARE).header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"roomId":%s,"content":"질문"}
                                    """.formatted(roomId)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.errors.roomId").isString());
        }
        for (Object invalid : List.of(" \u00a0\u3000 ", "가".repeat(2001), 25)) {
            mvc.perform(post(COMPARE).header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    {"roomId":25,"content":%s}
                                    """.formatted(json.writeValueAsString(invalid))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.errors.content").isString());
        }

        mvc.perform(get(HISTORY).header("Authorization", adminToken).param("cursor", "!"))
                .andExpect(status().isBadRequest());
        mvc.perform(get(HISTORY).header("Authorization", adminToken).param("size", "101"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(rooms, evaluations, runner);
    }

    @Test
    void requiresTheAdminsOwnRoom() throws Exception {
        mvc.perform(post(COMPARE).header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_QUESTION))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("CHAT_ROOM_NOT_FOUND"));

        when(rooms.findById(25L)).thenReturn(mock(ChatRoom.class));
        mvc.perform(post(COMPARE).header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_QUESTION))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.errorCode").value("CHAT_ROOM_FORBIDDEN"));

        verifyNoInteractions(evaluations, runner);
    }

    @Test
    void comparesAndOnlyReturnsTheStoredDetailToItsOwner() throws Exception {
        when(rooms.findByIdAndMemberId(25L, 11L)).thenReturn(mock(ChatRoom.class));
        String question = "수료증은 어디서 발급받나요?";
        List<ChatSource> sources = List.of(new ChatSource("FAQ", 19L, "수료증 발급", null, null));
        when(runner.run(25L, 11L, question, false)).thenReturn(new EvaluationResult(
                EvaluationResult.Status.SUCCESS, "LLM", "기본 답변", sources, 8000L, 2, 1800L, 200L, null, null));
        when(runner.run(25L, 11L, question, true)).thenReturn(new EvaluationResult(
                EvaluationResult.Status.SUCCESS, "FAQ", "FAQ 답변", sources, 1200L, 0, 0L, 0L,
                new EvaluationResult.Faq(0.8645, 19L, "ACCEPTED", 0.95, 1, 620L, 24L), null));
        when(evaluations.insert(any())).thenReturn(1);

        mvc.perform(post(COMPARE).header("Authorization", adminToken).contentType(MediaType.APPLICATION_JSON)
                        .content(VALID_QUESTION))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.createdAt").isString())
                .andExpect(jsonPath("$.data.content").value(question))
                .andExpect(jsonPath("$.data.status").value("SUCCESS"))
                .andExpect(jsonPath("$.data.baseline.sources[0].docNo").hasJsonPath())
                .andExpect(jsonPath("$.data.optimized.faq.decisionTokens").value(620))
                .andExpect(jsonPath("$.data.comparison.llmCallsSaved").value(2))
                .andExpect(jsonPath("$.data.comparison.llmTokenReductionPct").value(100.0))
                .andExpect(jsonPath("$.data.comparison.latencyReductionPct").value(85.0));

        ArgumentCaptor<ChatEvaluation> row = ArgumentCaptor.forClass(ChatEvaluation.class);
        verify(evaluations).insert(row.capture());
        ChatEvaluation saved = row.getValue();
        assertThat(saved.memberId()).isEqualTo(11L);
        when(evaluations.findByIdAndMemberId(saved.evaluationId(), 11L)).thenReturn(Optional.of(saved));

        mvc.perform(get(HISTORY + "/" + saved.evaluationId()).header("Authorization", token(33L, MemberRole.ADMIN)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("EVALUATION_NOT_FOUND"));
        mvc.perform(get(HISTORY + "/" + saved.evaluationId()).header("Authorization", adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.baseline.answer").value("기본 답변"))
                .andExpect(jsonPath("$.data.optimized.answer").value("FAQ 답변"));
        verify(runner).run(25L, 11L, question, false);
        verify(runner).run(25L, 11L, question, true);
        verify(rooms).findByIdAndMemberId(25L, 11L);
    }

    private String token(long id, MemberRole role) {
        Member member = mock(Member.class);
        when(member.getMemberRole()).thenReturn(role);
        when(members.findById(id)).thenReturn(member);
        return "Bearer " + tokens.issue(id, 0).accessToken();
    }
}
