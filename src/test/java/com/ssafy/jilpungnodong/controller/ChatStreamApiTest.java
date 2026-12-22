package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecision;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecisionStatus;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.FaqSearchResult;
import com.ssafy.jilpungnodong.service.FaqAnswerDecisionService;
import com.ssafy.jilpungnodong.service.FaqService;
import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.chat.ChatMessageResponse;
import com.ssafy.jilpungnodong.dto.chat.CreateChatMessageRequest;
import com.ssafy.jilpungnodong.dto.metrics.ChatMetricsResult;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.entity.MessageRole;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.entity.MetricsResponseType;
import com.ssafy.jilpungnodong.entity.MetricsStatus;
import com.ssafy.jilpungnodong.exception.BusinessException;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;
import com.ssafy.jilpungnodong.service.ChatMessageService;
import com.ssafy.jilpungnodong.service.ChatMetricsService;
import com.ssafy.jilpungnodong.service.LlmUsageFixtures;
import com.ssafy.jilpungnodong.service.LlmUsageLedger;
import com.ssafy.jilpungnodong.service.McpChatService;
import com.ssafy.jilpungnodong.service.SourceCollector;
import com.ssafy.jilpungnodong.support.SseTestSupport;
import com.ssafy.jilpungnodong.support.SseTestSupport.SseEvent;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.after;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * POST /api/v1/chat-rooms/{roomId}/messages 의 SSE 계약을 확인한다. DB, LLM, MCP 는 호출하지 않는다
 * (ChatMessageService 와 McpChatService 를 목으로 바꾸고, 모델 응답은 Flux 로 직접 만든다).
 * 모든 요청이 Accept: text/event-stream 이라, 스트림 전의 오류도 JSON 으로 나오는지를 함께 본다.
 */
@SpringBootTest(properties = {
        "app.chat.stream-idle-timeout=5s",
        "app.chat.stream-max-duration=30s",
        "app.chat.answer-mode=baseline"
})
@AutoConfigureMockMvc
class ChatStreamApiTest {

    private static final long MEMBER_ID = 7L;
    private static final long ROOM_ID = 1L;
    private static final long USER_MESSAGE_ID = 10L;
    private static final long ASSISTANT_MESSAGE_ID = 11L;
    private static final String QUESTION = "연차 수당은 어떻게 계산하나요?";
    private static final String REQUEST_BODY = "{\"content\":\"" + QUESTION + "\"}";

    @Autowired MockMvc mvc;
    @Autowired JwtTokenProvider jwt;
    @Autowired ObjectMapper json;

    // 사용자 JWT 를 JWT 체인이 인정하도록 회원이 있는 것처럼 보이게 한다(DB 에 의존하지 않는다).
    @MockitoBean MemberMapper members;
    @MockitoBean ChatMessageService chatMessages;
    @MockitoBean McpChatService mcpChat;
    // 지표 기록은 DB 에 쓰지 않고 호출만 확인한다. 종료 경로마다 정확히 한 번 불리는지가 이 클래스의 관심사이다.
    @MockitoBean ChatMetricsService metrics;
    @MockitoBean FaqService faqSearch;
    @MockitoBean FaqAnswerDecisionService faqDecision;

    // ----- 정상 스트림 -----

    @Test
    @DisplayName("정상 스트림은 meta, delta들, done 순서로 흐르고 답변과 출처를 저장한 뒤 done 을 보낸다")
    void streamsMetaDeltaAndDone() throws Exception {
        stubQuestion();
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
        LlmUsageFixtures.reported(ledger, "gpt-test", 20, 7);
        stubAnswerWithUsage(
                Flux.just("연차 수당은 ", "통상임금으로 ", "계산합니다."), ledger, rulingItem(), faqItemWithoutOptionalFields());
        when(chatMessages.createAssistantMessage(eq(MEMBER_ID), eq(ROOM_ID), eq(USER_MESSAGE_ID), anyString(), any()))
                .thenReturn(assistantMessage());

        String body = streamBody(REQUEST_BODY);
        List<SseEvent> events = SseTestSupport.parse(body);

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "delta", "delta", "done");
        assertThat(body).endsWith("\n\n").doesNotContain("\"success\"");

        JsonNode meta = json.readTree(events.get(0).data());
        assertThat(meta.propertyNames()).containsExactlyInAnyOrder("requestId", "roomId", "userMessageId");
        assertThat(UUID.fromString(meta.get("requestId").asString())).isNotNull();
        assertThat(meta.get("roomId").asLong()).isEqualTo(ROOM_ID);
        assertThat(meta.get("userMessageId").asLong()).isEqualTo(USER_MESSAGE_ID);

        assertThat(deltaTexts(events)).containsExactly("연차 수당은 ", "통상임금으로 ", "계산합니다.");

        JsonNode done = json.readTree(events.get(4).data());
        assertThat(done.propertyNames()).containsExactlyInAnyOrder("assistantMessageId", "responseType", "sources");
        assertThat(done.get("assistantMessageId").asLong()).isEqualTo(ASSISTANT_MESSAGE_ID);
        assertThat(done.get("responseType").asString()).isEqualTo("LLM");

        JsonNode sources = done.get("sources");
        assertThat(sources.size()).isEqualTo(2);
        for (JsonNode source : sources) {
            assertThat(source.propertyNames()).containsExactly("type", "id", "title", "docNo", "answeredAt");
        }
        assertThat(json.readTree(sources.get(0).toString())).isEqualTo(json.readTree("""
                {"type":"RULING","id":3021,"title":"임금 지급 시기","docNo":"근로개선정책과-1234","answeredAt":"2019-05-20"}"""));
        assertThat(json.readTree(sources.get(1).toString())).isEqualTo(json.readTree("""
                {"type":"FAQ","id":5,"title":"연차 사용","docNo":null,"answeredAt":null}"""));

        // 저장한 답변은 delta 를 이은 것이고, 저장한 sources 는 done 으로 보낸 것과 같은 형식이다.
        ArgumentCaptor<JsonNode> savedSources = ArgumentCaptor.forClass(JsonNode.class);
        verify(chatMessages).createAssistantMessage(
                eq(MEMBER_ID), eq(ROOM_ID), eq(USER_MESSAGE_ID), eq("연차 수당은 통상임금으로 계산합니다."), savedSources.capture());
        assertThat(savedSources.getValue().isArray()).isTrue();
        assertThat(json.readTree(savedSources.getValue().toString())).isEqualTo(sources);

        ArgumentCaptor<CreateChatMessageRequest> saved = ArgumentCaptor.forClass(CreateChatMessageRequest.class);
        verify(chatMessages).createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), saved.capture());
        assertThat(saved.getValue().content()).isEqualTo(QUESTION);
        verify(mcpChat).stream(ROOM_ID, MEMBER_ID, QUESTION);

        // 지표는 meta 의 requestId 로 한 번 시작하고 SUCCESS 로 한 번 끝나며, 호출별 사용량을 합산해 남긴다.
        ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS, events);
        assertThat(result.errorCode()).isNull();
        assertThat(result.responseType()).isEqualTo(MetricsResponseType.LLM);
        assertThat(result.llmCallCount()).isEqualTo(2);
        assertThat(result.inputTokens()).isEqualTo(28L);
        assertThat(result.outputTokens()).isEqualTo(12L);
        assertThat(result.latencyMs()).isNotNegative();
        assertThat(json.readTree(result.modelUsage())).isEqualTo(json.readTree("""
                {"calls":[{"model":"gpt-test","inputTokens":8,"outputTokens":5},
                          {"model":"gpt-test","inputTokens":20,"outputTokens":7}]}"""));
        verifyNoInteractions(faqSearch, faqDecision);
    }

    @Test
    @DisplayName("지표는 답변을 저장한 뒤에 SUCCESS 로 끝낸다")
    void metricsAreFinishedAfterAnswerIsSaved() throws Exception {
        stubQuestion();
        stubAnswer(Flux.just("답변"));
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenReturn(assistantMessage());

        streamBody(REQUEST_BODY);

        InOrder order = inOrder(chatMessages, metrics);
        order.verify(chatMessages).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        order.verify(metrics).finish(any(UUID.class), eq(USER_MESSAGE_ID), any(ChatMetricsResult.class));
    }

    @Test
    @DisplayName("지표 기록이 예외를 던져도 답변 저장과 done 은 그대로 끝난다")
    void metricsFailureDoesNotAffectAnswer() throws Exception {
        stubQuestion();
        stubAnswer(Flux.just("답변"));
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenReturn(assistantMessage());
        doThrow(new IllegalStateException("metrics down")).when(metrics)
                .finish(any(UUID.class), anyLong(), any(ChatMetricsResult.class));

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "done");
        verify(chatMessages).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("사용량을 보고하지 않은 호출이 있으면 토큰은 NULL 이고 model_usage 에는 null 이 그대로 남는다")
    void unreportedCallLeavesTokensNull() throws Exception {
        stubQuestion();
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
        LlmUsageFixtures.started(ledger);
        stubAnswerWithUsage(Flux.just("답변"), ledger);
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenReturn(assistantMessage());

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS, events);
        assertThat(result.responseType()).isEqualTo(MetricsResponseType.LLM);
        assertThat(result.llmCallCount()).isEqualTo(2);
        assertThat(result.inputTokens()).isNull();
        assertThat(result.outputTokens()).isNull();
        assertThat(result.modelUsage()).contains("\"model\":null").contains("\"inputTokens\":null");
    }

    @Test
    @DisplayName("출처가 없으면 done 의 sources 는 빈 배열이고 같은 빈 배열을 저장한다")
    void emptySources() throws Exception {
        stubQuestion();
        stubAnswer(Flux.just("검색된 자료가 없습니다."));
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenReturn(assistantMessage());

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "done");
        JsonNode sources = json.readTree(events.get(2).data()).get("sources");
        assertThat(sources.isArray()).isTrue();
        assertThat(sources.size()).isZero();

        ArgumentCaptor<JsonNode> savedSources = ArgumentCaptor.forClass(JsonNode.class);
        verify(chatMessages).createAssistantMessage(
                eq(MEMBER_ID), eq(ROOM_ID), eq(USER_MESSAGE_ID), eq("검색된 자료가 없습니다."), savedSources.capture());
        assertThat(savedSources.getValue().isArray()).isTrue();
        assertThat(savedSources.getValue().size()).isZero();
    }

    @Test
    @DisplayName("한글, 줄바꿈, 따옴표가 든 조각도 한 줄 JSON 으로 보내고 빈 조각은 보내지 않는다")
    void deltaTextIsEscapedAndEmptyChunksAreSkipped() throws Exception {
        stubQuestion();
        stubAnswer(Flux.just("첫 줄\n둘째 줄 \"인용\"", "", "끝"));
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenReturn(assistantMessage());

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "delta", "done");
        assertThat(deltaTexts(events)).containsExactly("첫 줄\n둘째 줄 \"인용\"", "끝");
        verify(chatMessages).createAssistantMessage(
                eq(MEMBER_ID), eq(ROOM_ID), eq(USER_MESSAGE_ID), eq("첫 줄\n둘째 줄 \"인용\"끝"), any());
    }

    @Test
    @DisplayName("질문 길이는 2000자까지 받는다")
    void acceptsContentOfExactlyMaxLength() throws Exception {
        String content = "가".repeat(2000);
        when(chatMessages.createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), any())).thenReturn(userMessage(content));
        when(mcpChat.stream(ROOM_ID, MEMBER_ID, content))
                .thenReturn(new AssistantStream(Flux.just("답"), new SourceCollector()));
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenReturn(assistantMessage());

        List<SseEvent> events = SseTestSupport.parse(streamBody("{\"content\":\"" + content + "\"}"));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "done");
    }

    // ----- 스트림 전 오류(JSON) -----

    @Test
    @DisplayName("토큰이 없거나 위조된 토큰이면 401 JSON 이고 아무것도 호출하지 않는다")
    void unauthorized() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(
                ask(REQUEST_BODY, null),
                ask(REQUEST_BODY, "Bearer forged.token.value"))) {
            mvc.perform(request)
                    .andExpect(status().isUnauthorized())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.success").value(false))
                    .andExpect(jsonPath("$.errorCode").value("UNAUTHORIZED"));
        }
        verifyNoInteractions(chatMessages, mcpChat, metrics);
    }

    @Test
    @DisplayName("타인의 방이면 403 CHAT_ROOM_FORBIDDEN JSON 이고 모델을 호출하지 않는다")
    void forbiddenRoom() throws Exception {
        when(chatMessages.createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), any()))
                .thenThrow(new BusinessException(ErrorCode.CHAT_ROOM_FORBIDDEN));

        expectJsonError(REQUEST_BODY, 403, "CHAT_ROOM_FORBIDDEN");

        verifyNoInteractions(mcpChat, metrics);
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("없는 방이면 404 CHAT_ROOM_NOT_FOUND JSON 이고 모델을 호출하지 않는다")
    void missingRoom() throws Exception {
        when(chatMessages.createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), any()))
                .thenThrow(new BusinessException(ErrorCode.CHAT_ROOM_NOT_FOUND));

        expectJsonError(REQUEST_BODY, 404, "CHAT_ROOM_NOT_FOUND");

        verifyNoInteractions(mcpChat, metrics);
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("질문이 null, 공백, 2000자 초과이거나 본문이 없으면 400 JSON 이고 저장도 모델 호출도 하지 않는다")
    void invalidContent() throws Exception {
        List<String> bodies = new ArrayList<>(List.of(
                "{}",
                "{\"content\":null}",
                "{\"content\":\"\"}",
                "{\"content\":\"  \\n\\t\"}",
                "{\"content\":\"" + "가".repeat(2001) + "\"}",
                "{"
        ));
        for (String body : bodies) {
            expectJsonError(body, 400, "VALIDATION_ERROR");
        }
        mvc.perform(ask("", bearer()))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));

        verifyNoInteractions(chatMessages, mcpChat, metrics);
    }

    @Test
    @DisplayName("0 이하의 방 ID 는 400 JSON 이고 저장도 모델 호출도 하지 않는다")
    void invalidRoomId() throws Exception {
        for (long roomId : new long[]{0, -1}) {
            mvc.perform(ask(roomId, REQUEST_BODY, bearer()))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                    .andExpect(jsonPath("$.errorCode").value("VALIDATION_ERROR"));
        }
        verifyNoInteractions(chatMessages, mcpChat, metrics);
    }

    @Test
    @DisplayName("stream() 이 동기 예외를 던지면 503 으로 바꾸지 않고 500 JSON 이며 질문은 저장된 채로 남는다")
    void synchronousStreamFailureIsInternalError() throws Exception {
        stubQuestion();
        when(mcpChat.stream(ROOM_ID, MEMBER_ID, QUESTION)).thenThrow(new IllegalArgumentException("bad"));

        expectJsonError(REQUEST_BODY, 500, "INTERNAL_ERROR");

        verify(chatMessages).createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), any());
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        // 접수된 요청이라 FAILED 로 한 번 남기고, 모델을 한 번도 부르지 않았으므로 응답 종류와 토큰은 비어 있다.
        ChatMetricsResult result = verifySingleFinish(MetricsStatus.FAILED);
        // error 이벤트를 보내지 않는 경로라 오류 코드는 남기지 않는다.
        assertThat(result.errorCode()).isNull();
        assertThat(result.responseType()).isNull();
        assertThat(result.llmCallCount()).isZero();
        assertThat(result.inputTokens()).isNull();
        assertThat(result.outputTokens()).isNull();
    }

    // ----- 스트림 중 오류(error 이벤트) -----

    @Test
    @DisplayName("답변 도중 모델이 실패하면 error AI_UNAVAILABLE 로 끝나고 done 도 저장도 없다")
    void failureAfterSomeDeltas() throws Exception {
        stubQuestion();
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.started(ledger);
        stubAnswerWithUsage(Flux.concat(Flux.just("일부 답변"), Flux.error(new IllegalStateException("llm down"))), ledger);

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "error");
        assertAiUnavailable(events.get(2));
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        // 호출은 시작됐지만 사용량이 오기 전에 실패했으므로 응답 종류는 LLM, 토큰은 NULL 이다.
        ChatMetricsResult result = verifySingleFinish(MetricsStatus.FAILED, events);
        assertThat(result.errorCode()).isEqualTo("AI_UNAVAILABLE");
        assertThat(result.responseType()).isEqualTo(MetricsResponseType.LLM);
        assertThat(result.llmCallCount()).isEqualTo(1);
        assertThat(result.inputTokens()).isNull();
    }

    @Test
    @DisplayName("delta 없이 바로 모델이 실패하면 meta 다음에 error AI_UNAVAILABLE 이다")
    void failureBeforeAnyDelta() throws Exception {
        stubQuestion();
        stubAnswer(Flux.error(new IllegalStateException("mcp connect failed")));

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "error");
        assertAiUnavailable(events.get(1));
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        verifySingleFailure("AI_UNAVAILABLE", events);
    }

    @Test
    @DisplayName("답변이 비어 있으면 저장하지 않고 error AI_UNAVAILABLE 이고 지표는 FAILED 이다")
    void emptyAnswer() throws Exception {
        stubQuestion();
        stubAnswer(Flux.empty());

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "error");
        assertAiUnavailable(events.get(1));
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        verifySingleFailure("AI_UNAVAILABLE", events);
    }

    @Test
    @DisplayName("공백뿐인 답변도 저장하지 않고 error AI_UNAVAILABLE 이다")
    void blankAnswer() throws Exception {
        stubQuestion();
        stubAnswer(Flux.just(" ", "\n"));

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "delta", "error");
        assertAiUnavailable(events.get(3));
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        verifySingleFailure("AI_UNAVAILABLE", events);
    }

    @Test
    @DisplayName("답변 저장이 실패하면 done 없이 error INTERNAL_ERROR 로 끝난다")
    void answerSaveFailure() throws Exception {
        stubQuestion();
        stubAnswer(Flux.just("답변"));
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenThrow(new IllegalStateException("db down"));

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "error");
        JsonNode error = json.readTree(events.get(2).data());
        assertThat(error.propertyNames()).containsExactly("errorCode", "message", "actions");
        assertThat(error.get("errorCode").asString()).isEqualTo("INTERNAL_ERROR");
        assertThat(error.get("message").asString()).isEqualTo(ErrorCode.INTERNAL_ERROR.getMessage());
        assertThat(error.get("actions").isArray()).isTrue();
        assertThat(error.get("actions")).isEmpty();
        verifySingleFailure("INTERNAL_ERROR", events);
    }

    @Test
    @DisplayName("도구를 쓸 수 없어 스트림이 실패하면 delta 없이 error TOOL_UNAVAILABLE 과 안내 동작으로 끝나고 저장은 없다")
    void toolUnavailableBeforeAnyDelta() throws Exception {
        stubQuestion();
        stubAnswer(Flux.error(new McpToolUnavailableException("도구 목록 실패", new IllegalStateException("connect"))));

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "error");
        assertToolUnavailable(events.get(1));
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        verifySingleFailure("TOOL_UNAVAILABLE", events);
    }

    @Test
    @DisplayName("McpToolUnavailableException 이 다른 예외의 원인으로 감싸여 와도 error TOOL_UNAVAILABLE 이다")
    void toolUnavailableWrappedInCause() throws Exception {
        stubQuestion();
        stubAnswer(Flux.error(new RuntimeException("wrapper",
                new IllegalStateException("middle", new McpToolUnavailableException("도구 호출 실패", null)))));

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "error");
        assertToolUnavailable(events.get(1));
        verifySingleFailure("TOOL_UNAVAILABLE", events);
    }

    @Test
    @DisplayName("일부 답변이 나간 뒤 도구가 실패해도 error TOOL_UNAVAILABLE 이고 부분 답변은 저장하지 않는다")
    void toolUnavailableAfterSomeDeltas() throws Exception {
        stubQuestion();
        stubAnswer(Flux.concat(Flux.just("일부 답변"),
                Flux.error(new McpToolUnavailableException("도구 호출 실패", new IllegalStateException("denied")))));

        List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "error");
        assertToolUnavailable(events.get(2));
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        verifySingleFailure("TOOL_UNAVAILABLE", events);
    }

    // ----- 연결 끊김 통지 -----

    @Test
    @DisplayName("스트리밍 중에 연결 끊김이 알려지면 모델 구독을 취소하고 답변을 저장하지 않으며 CANCELLED 로 한 번 남긴다")
    void disconnectWhileStreamingRecordsCancelledOnce() throws Exception {
        stubQuestion();
        CountDownLatch cancelled = new CountDownLatch(1);
        stubAnswer(Flux.concat(Flux.just("일부"), Flux.never()).doOnCancel(cancelled::countDown));

        MvcResult started = mvc.perform(ask(REQUEST_BODY, bearer()))
                .andExpect(request().asyncStarted())
                .andReturn();
        // 첫 delta 가 나간 뒤에는 답변 저장이 시작되기 전이라 세션은 STREAMING 이다.
        await().atMost(Duration.ofSeconds(10)).until(() ->
                started.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("event:delta"));

        notifyDisconnect(started);

        assertThat(cancelled.await(10, TimeUnit.SECONDS)).as("model subscription cancelled").isTrue();
        verify(metrics, timeout(10_000)).finish(any(UUID.class), eq(USER_MESSAGE_ID), any(ChatMetricsResult.class));
        verify(metrics, after(500).times(1)).finish(any(UUID.class), eq(USER_MESSAGE_ID), any(ChatMetricsResult.class));
        assertThat(verifySingleFinish(MetricsStatus.CANCELLED).errorCode()).isNull();
        verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
    }

    @Test
    @DisplayName("답변 저장 중에 연결 끊김이 알려져도 답변은 저장됐으므로 지표는 SUCCESS 로 한 번만 남는다")
    void disconnectWhileSavingRecordsSuccessOnce() throws Exception {
        stubQuestion();
        LlmUsageLedger ledger = new LlmUsageLedger();
        LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
        stubAnswerWithUsage(Flux.just("답변"), ledger);
        CountDownLatch saving = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                .thenAnswer(invocation -> {
                    saving.countDown();
                    release.await(10, TimeUnit.SECONDS);
                    return assistantMessage();
                });

        MvcResult started = mvc.perform(ask(REQUEST_BODY, bearer()))
                .andExpect(request().asyncStarted())
                .andReturn();
        try {
            // 저장이 막혀 있는 동안은 세션이 SAVING 이다. 끊김 통지는 이 상태에서 닿는다.
            assertThat(saving.await(10, TimeUnit.SECONDS)).as("answer save started").isTrue();
            notifyDisconnect(started);

            // 저장이 끝나기 전에는 끝난 결과가 정해지지 않으므로 어떤 상태로도 finish 하지 않는다.
            await().during(Duration.ofMillis(500)).atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                    verify(metrics, never()).finish(any(UUID.class), anyLong(), any(ChatMetricsResult.class)));
        } finally {
            release.countDown();
        }

        verify(metrics, timeout(10_000)).finish(any(UUID.class), eq(USER_MESSAGE_ID), any(ChatMetricsResult.class));
        verify(metrics, after(500).times(1)).finish(any(UUID.class), eq(USER_MESSAGE_ID), any(ChatMetricsResult.class));
        ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS);
        assertThat(result.errorCode()).isNull();
        assertThat(result.inputTokens()).isEqualTo(8L);
        assertThat(result.outputTokens()).isEqualTo(5L);
        verify(chatMessages).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
    }

    /**
     * 컨테이너가 끊긴 연결을 알릴 때처럼 비동기 리스너에 오류와 완료를 차례로 통지한다. 호출한 스레드에서 동기로 실행되므로
     * 통지가 어느 상태에 닿는지는 호출 시점이 아니라 테스트가 정한다.
     */
    private void notifyDisconnect(MvcResult started) throws IOException {
        MockAsyncContext context = (MockAsyncContext) started.getRequest().getAsyncContext();
        AsyncEvent failure = new AsyncEvent(context, new IOException("Broken pipe"));
        for (AsyncListener listener : new ArrayList<>(context.getListeners())) {
            listener.onError(failure);
        }
        context.complete();
    }

    /**
     * 유휴 타임아웃을 실제로 넘겨 보는 케이스만 짧은 값(1s)을 쓴다. 다른 케이스는 느린 CI 에서도 타임아웃에 걸리지 않도록
     * 바깥 클래스의 5s 를 쓴다. 속성이 다르므로 이 그룹은 스프링 컨텍스트를 따로 띄운다.
     */
    @Nested
    @TestPropertySource(properties = "app.chat.stream-idle-timeout=1s")
    class IdleTimeout {

        @Test
        @DisplayName("모델 신호가 유휴 시간을 넘겨 멈추면 error AI_UNAVAILABLE 로 끝나고 부분 답변은 저장하지 않는다")
        void idleTimeout() throws Exception {
            stubQuestion();
            stubAnswer(Flux.concat(Flux.just("일부"), Flux.never()));

            List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

            assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "error");
            assertAiUnavailable(events.get(2));
            verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
            verifySingleFailure("AI_UNAVAILABLE", events);
        }

        @Test
        @DisplayName("첫 신호부터 오지 않아도 유휴 시간이 지나면 meta 다음에 error AI_UNAVAILABLE 이다")
        void idleTimeoutBeforeFirstSignal() throws Exception {
            stubQuestion();
            stubAnswer(Flux.never());

            List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

            assertThat(events).extracting(SseEvent::name).containsExactly("meta", "error");
            assertAiUnavailable(events.get(1));
            verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
            verifySingleFailure("AI_UNAVAILABLE", events);
        }
    }

    // ----- 도우미 -----

    private String bearer() {
        when(members.findById(MEMBER_ID)).thenReturn(Member.create("user@example.com", "encoded", "테스트회원"));
        return "Bearer " + jwt.issue(MEMBER_ID, 0).accessToken();
    }

    @Nested
    @TestPropertySource(properties = "app.chat.answer-mode=optimized")
    class Optimized {

        @Test
        void acceptedFaqUsesSharedStreamAndSavesSources() throws Exception {
            acceptedFaq();
            stubQuestion();
            when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                    .thenReturn(assistantMessage());

            List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));
            assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "done");
            assertThat(deltaTexts(events)).containsExactly("FAQ 답변");
            JsonNode done = json.readTree(events.get(2).data());
            assertThat(done.get("responseType").asString()).isEqualTo("FAQ");
            ArgumentCaptor<JsonNode> saved = ArgumentCaptor.forClass(JsonNode.class);
            verify(chatMessages).createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), any());
            verify(chatMessages).createAssistantMessage(
                    eq(MEMBER_ID), eq(ROOM_ID), eq(USER_MESSAGE_ID), eq("FAQ 답변"), saved.capture());
            assertThat(json.readTree(saved.getValue().toString())).isEqualTo(done.get("sources"));
            assertThat(done.get("sources").get(0)).isEqualTo(json.readTree("""
                    {"type":"FAQ","id":5,"title":"연차 사용","docNo":null,"answeredAt":null}"""));
            verifyNoInteractions(mcpChat);

            // FAQ 답변도 지표는 한 번 SUCCESS 로 끝나고, 모델을 부르지 않았어도 응답 종류는 FAQ 이다.
            ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS, events);
            assertThat(result.responseType()).isEqualTo(MetricsResponseType.FAQ);
            assertThat(result.llmCallCount()).isZero();
            assertThat(result.inputTokens()).isNull();
            assertThat(result.outputTokens()).isNull();
            // 판정 점수와 결과, 후보 검색 임베딩 토큰, 판정 호출 수와 토큰이 함께 남는다.
            assertThat(result.faqSimilarity()).isEqualTo(0.93);
            assertThat(result.jevResult()).isEqualTo("ACCEPTED");
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(json.readTree(result.jevMetrics())).isEqualTo(json.readTree("""
                    {"calls":2,"totalTokens":242}"""));
        }

        @ParameterizedTest
        @EnumSource(
                value = FaqAnswerDecisionStatus.class, names = {"REJECTED", "UNDETERMINED"})
        void unacceptedFaqFallsBackWithOriginalQuestion(FaqAnswerDecisionStatus status) throws Exception {
            stubSearch(14L);
            when(faqDecision.evaluate(QUESTION, List.of(), null))
                    .thenReturn(new FaqAnswerDecision(status, null, null, null, 0, 120L, 0.55, 1));
            stubQuestion();
            stubAnswer(Flux.just("LLM 답변"));
            when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                    .thenReturn(assistantMessage());

            List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));
            assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "done");
            assertThat(json.readTree(events.get(2).data()).get("responseType").asString()).isEqualTo("LLM");
            verify(mcpChat).stream(ROOM_ID, MEMBER_ID, QUESTION);
            verify(chatMessages).createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), any());
            // 목 스트림은 모델 호출을 기록하지 않아 응답 종류가 비어 있다. FAQ 로 남지 않는 것만 확인한다.
            ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS, events);
            assertThat(result.responseType()).isNotEqualTo(MetricsResponseType.FAQ);
            // 모델 경로로 답해도 판정 값은 같은 요청의 지표에 남는다.
            assertThat(result.faqSimilarity()).isEqualTo(0.55);
            assertThat(result.jevResult()).isEqualTo(status.name());
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(json.readTree(result.jevMetrics())).isEqualTo(json.readTree("""
                    {"calls":1,"totalTokens":120}"""));
        }

        @Test
        @DisplayName("판정을 건너뛰면 LLM 경로로 답하고 지표에는 후보 1위의 유사도와 SKIPPED 가 남는다")
        void skippedDecisionFallsBackAndKeepsTopSimilarity() throws Exception {
            FaqMatch lowTop = org.mockito.Mockito.mock(FaqMatch.class);
            when(lowTop.getSimilarity()).thenReturn(0.42);
            when(faqSearch.search(QUESTION)).thenReturn(new FaqSearchResult(List.of(lowTop), 14L));
            when(faqDecision.evaluate(QUESTION, List.of(lowTop), null)).thenReturn(
                    new FaqAnswerDecision(FaqAnswerDecisionStatus.SKIPPED, null, null, null, 0, 0L, null, 0));
            stubQuestion();
            stubAnswer(Flux.just("LLM 답변"));
            when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                    .thenReturn(assistantMessage());

            List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));
            assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "done");
            assertThat(deltaTexts(events)).containsExactly("LLM 답변");
            verify(mcpChat).stream(ROOM_ID, MEMBER_ID, QUESTION);
            ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS, events);
            assertThat(result.responseType()).isNotEqualTo(MetricsResponseType.FAQ);
            // 판정 점수는 없지만 후보 1위의 벡터 유사도와 임베딩 토큰은 남고, 판정 호출과 토큰은 0 으로 구분된다.
            assertThat(result.faqSimilarity()).isEqualTo(0.42);
            assertThat(result.jevResult()).isEqualTo("SKIPPED");
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(json.readTree(result.jevMetrics())).isEqualTo(json.readTree("""
                    {"calls":0,"totalTokens":0}"""));
        }

        @Test
        @DisplayName("판정 호출의 토큰을 알 수 없으면 jev_metrics 의 totalTokens 는 null 이다")
        void unknownDecisionTokensStayNull() throws Exception {
            stubSearch(null);
            when(faqDecision.evaluate(QUESTION, List.of(), null)).thenReturn(
                    new FaqAnswerDecision(FaqAnswerDecisionStatus.UNDETERMINED, null, null, null, 0, null, null, 1));
            stubQuestion();
            stubAnswer(Flux.just("LLM 답변"));
            when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                    .thenReturn(assistantMessage());

            streamBody(REQUEST_BODY);

            ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS);
            assertThat(result.faqSimilarity()).isNull();
            assertThat(result.jevResult()).isEqualTo("UNDETERMINED");
            assertThat(result.embeddingTokens()).isNull();
            assertThat(json.readTree(result.jevMetrics())).isEqualTo(json.readTree("""
                    {"calls":1,"totalTokens":null}"""));
        }

        @Test
        @DisplayName("판정 중 예외가 나도 검색에서 얻은 임베딩 토큰은 남기고 판정 값은 비운다")
        void decisionFailureKeepsEmbeddingTokens() throws Exception {
            stubSearch(14L);
            when(faqDecision.evaluate(QUESTION, List.of(), null)).thenThrow(new IllegalStateException("boom"));
            stubQuestion();
            stubAnswer(Flux.just("LLM 답변"));
            when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                    .thenReturn(assistantMessage());

            streamBody(REQUEST_BODY);

            ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS);
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(result.faqSimilarity()).isNull();
            assertThat(result.jevResult()).isNull();
            assertThat(result.jevMetrics()).isNull();
        }

        @Test
        @DisplayName("후보 검색이 실패하면 FAQ 판정 값은 모두 null 이고 모델 경로로 답한다")
        void searchFailureLeavesRoutingMetricsNull() throws Exception {
            when(faqSearch.search(QUESTION)).thenThrow(new IllegalStateException("embedding down"));
            stubQuestion();
            stubAnswer(Flux.just("LLM 답변"));
            when(chatMessages.createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any()))
                    .thenReturn(assistantMessage());

            streamBody(REQUEST_BODY);

            ChatMetricsResult result = verifySingleFinish(MetricsStatus.SUCCESS);
            assertThat(result.faqSimilarity()).isNull();
            assertThat(result.jevResult()).isNull();
            assertThat(result.embeddingTokens()).isNull();
            assertThat(result.jevMetrics()).isNull();
            verifyNoInteractions(faqDecision);
        }

        @Test
        @DisplayName("연결이 끊겨 CANCELLED 로 끝나도 이미 알게 된 임베딩과 판정 값을 남긴다")
        void cancelledRequestKeepsRoutingMetrics() throws Exception {
            stubSearch(14L);
            when(faqDecision.evaluate(QUESTION, List.of(), null)).thenReturn(new FaqAnswerDecision(
                    FaqAnswerDecisionStatus.REJECTED, null, null, null, 0, 120L, 0.55, 1));
            stubQuestion();
            CountDownLatch cancelled = new CountDownLatch(1);
            stubAnswer(Flux.concat(Flux.just("일부"), Flux.never()).doOnCancel(cancelled::countDown));

            MvcResult started = mvc.perform(ask(REQUEST_BODY, bearer()))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            await().atMost(Duration.ofSeconds(10)).until(() ->
                    started.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("event:delta"));

            notifyDisconnect(started);

            assertThat(cancelled.await(10, TimeUnit.SECONDS)).as("model subscription cancelled").isTrue();
            verify(metrics, timeout(10_000)).finish(any(UUID.class), eq(USER_MESSAGE_ID), any(ChatMetricsResult.class));
            verify(metrics, after(500).times(1))
                    .finish(any(UUID.class), eq(USER_MESSAGE_ID), any(ChatMetricsResult.class));
            ChatMetricsResult result = verifySingleFinish(MetricsStatus.CANCELLED);
            assertThat(result.faqSimilarity()).isEqualTo(0.55);
            assertThat(result.jevResult()).isEqualTo("REJECTED");
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(json.readTree(result.jevMetrics())).isEqualTo(json.readTree("""
                    {"calls":1,"totalTokens":120}"""));
            // 모델 사용량은 스트림 끝에서야 보고되므로 취소 시점에 알 수 없는 값은 추정하지 않고 비워 둔다.
            assertThat(result.inputTokens()).isNull();
            assertThat(result.outputTokens()).isNull();
        }

        @Test
        @DisplayName("모델 스트림이 오류로 끝나 FAILED 여도 임베딩과 판정 값을 남긴다")
        void failedRequestKeepsRoutingMetrics() throws Exception {
            stubSearch(14L);
            when(faqDecision.evaluate(QUESTION, List.of(), null)).thenReturn(new FaqAnswerDecision(
                    FaqAnswerDecisionStatus.UNDETERMINED, null, null, null, 0, null, 0.8, 1));
            stubQuestion();
            stubAnswer(Flux.concat(Flux.just("일부"), Flux.error(new IllegalStateException("model down"))));

            List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

            assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "error");
            ChatMetricsResult result = verifySingleFinish(MetricsStatus.FAILED, events);
            assertThat(result.errorCode()).isEqualTo("AI_UNAVAILABLE");
            assertThat(result.faqSimilarity()).isEqualTo(0.8);
            assertThat(result.jevResult()).isEqualTo("UNDETERMINED");
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(json.readTree(result.jevMetrics())).isEqualTo(json.readTree("""
                    {"calls":1,"totalTokens":null}"""));
        }

        @Test
        @DisplayName("취소 시점에 일부 호출만 사용량을 보고했으면 토큰 합은 비우고 호출별 내역과 판정 값은 남긴다")
        void cancelledWithPartialModelUsageKeepsKnownValuesOnly() throws Exception {
            stubRejectedDecision();
            stubQuestion();
            LlmUsageLedger ledger = new LlmUsageLedger();
            LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
            LlmUsageFixtures.started(ledger);
            CountDownLatch cancelled = new CountDownLatch(1);
            stubAnswerWithUsage(Flux.concat(Flux.just("일부"), Flux.never()).doOnCancel(cancelled::countDown), ledger);

            MvcResult started = mvc.perform(ask(REQUEST_BODY, bearer()))
                    .andExpect(request().asyncStarted())
                    .andReturn();
            await().atMost(Duration.ofSeconds(10)).until(() ->
                    started.getResponse().getContentAsString(StandardCharsets.UTF_8).contains("event:delta"));

            notifyDisconnect(started);

            assertThat(cancelled.await(10, TimeUnit.SECONDS)).as("model subscription cancelled").isTrue();
            verify(metrics, timeout(10_000)).finish(any(UUID.class), eq(USER_MESSAGE_ID), any(ChatMetricsResult.class));
            ChatMetricsResult result = verifySingleFinish(MetricsStatus.CANCELLED);
            assertThat(result.llmCallCount()).isEqualTo(2);
            assertThat(result.inputTokens()).isNull();
            assertThat(result.outputTokens()).isNull();
            assertThat(result.modelUsage()).contains("\"inputTokens\":8").contains("\"outputTokens\":5");
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(result.jevResult()).isEqualTo("REJECTED");
        }

        @Test
        @DisplayName("모델 사용량이 모두 보고된 뒤 실패하면 토큰 합과 판정 값을 함께 남긴다")
        void failedAfterUsageReportedKeepsTokensAndRoutingMetrics() throws Exception {
            stubRejectedDecision();
            stubQuestion();
            LlmUsageLedger ledger = new LlmUsageLedger();
            LlmUsageFixtures.reported(ledger, "gpt-test", 8, 5);
            stubAnswerWithUsage(
                    Flux.concat(Flux.just("일부"), Flux.error(new IllegalStateException("model down"))), ledger);

            List<SseEvent> events = SseTestSupport.parse(streamBody(REQUEST_BODY));

            ChatMetricsResult result = verifySingleFinish(MetricsStatus.FAILED, events);
            assertThat(result.inputTokens()).isEqualTo(8L);
            assertThat(result.outputTokens()).isEqualTo(5L);
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(result.jevResult()).isEqualTo("REJECTED");
        }

        @Test
        @DisplayName("stream() 이 동기 예외로 실패해도 FAILED 행에 임베딩과 판정 값을 남긴다")
        void synchronousStreamFailureKeepsRoutingMetrics() throws Exception {
            stubRejectedDecision();
            stubQuestion();
            when(mcpChat.stream(ROOM_ID, MEMBER_ID, QUESTION)).thenThrow(new IllegalArgumentException("bad"));

            mvc.perform(ask(REQUEST_BODY, bearer())).andExpect(status().is(500));

            ChatMetricsResult result = verifySingleFinish(MetricsStatus.FAILED);
            assertThat(result.llmCallCount()).isZero();
            assertThat(result.faqSimilarity()).isEqualTo(0.55);
            assertThat(result.jevResult()).isEqualTo("REJECTED");
            assertThat(result.embeddingTokens()).isEqualTo(14L);
            assertThat(json.readTree(result.jevMetrics())).isEqualTo(json.readTree("""
                    {"calls":1,"totalTokens":120}"""));
        }

        private void stubRejectedDecision() {
            stubSearch(14L);
            when(faqDecision.evaluate(QUESTION, List.of(), null)).thenReturn(new FaqAnswerDecision(
                    FaqAnswerDecisionStatus.REJECTED, null, null, null, 0, 120L, 0.55, 1));
        }

        private FaqMatch acceptedFaq() {
            FaqMatch faq = org.mockito.Mockito.mock(FaqMatch.class);
            when(faq.getFaqId()).thenReturn(5L);
            when(faq.getTitle()).thenReturn("연차 사용");
            when(faq.getAnswer()).thenReturn("FAQ 답변");
            when(faqSearch.search(QUESTION)).thenReturn(new FaqSearchResult(List.of(faq), 14L));
            when(faqDecision.evaluate(QUESTION, List.of(faq), null)).thenReturn(new FaqAnswerDecision(
                    FaqAnswerDecisionStatus.ACCEPTED, faq, null, null, 0, 242L, 0.93, 2));
            return faq;
        }

        private void stubSearch(Long embeddingTokens) {
            when(faqSearch.search(QUESTION)).thenReturn(new FaqSearchResult(List.of(), embeddingTokens));
        }
    }

    private MockHttpServletRequestBuilder ask(String body, String authorization) {
        return ask(ROOM_ID, body, authorization);
    }

    private MockHttpServletRequestBuilder ask(long roomId, String body, String authorization) {
        MockHttpServletRequestBuilder builder = post("/api/v1/chat-rooms/{roomId}/messages", roomId)
                .accept(MediaType.TEXT_EVENT_STREAM)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body);
        if (authorization != null) {
            builder.header("Authorization", authorization);
        }
        return builder;
    }

    /** 스트림 전 오류는 Accept 가 text/event-stream 이어도 해당 상태 코드의 JSON ErrorResponse 여야 한다. */
    private void expectJsonError(String body, int status, String errorCode) throws Exception {
        mvc.perform(ask(body, bearer()))
                .andExpect(status().is(status))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.success").value(false))
                .andExpect(jsonPath("$.errorCode").value(errorCode));
    }

    /**
     * 스트림을 끝까지 받아 본문을 돌려준다. 첫 flush 에서 응답이 커밋되므로 ASYNC 디스패치가 보안에 막혀도 상태는 200 으로
     * 남는다. 그래서 호출하는 쪽이 본문이 정상 이벤트로만 끝나는지(오류 JSON 이 덧붙지 않았는지)를 함께 확인한다.
     */
    private String streamBody(String body) throws Exception {
        MvcResult started = mvc.perform(ask(body, bearer()))
                .andExpect(request().asyncStarted())
                .andReturn();
        started.getAsyncResult(10_000);

        MvcResult finished = mvc.perform(asyncDispatch(started))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andReturn();
        return finished.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private void stubQuestion() {
        when(chatMessages.createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), any())).thenReturn(userMessage(QUESTION));
    }

    private void stubAnswer(Flux<String> content, SourceItem... items) {
        stubAnswerWithUsage(content, new LlmUsageLedger(), items);
    }

    private void stubAnswerWithUsage(Flux<String> content, LlmUsageLedger ledger, SourceItem... items) {
        SourceCollector collector = new SourceCollector();
        collector.addAll(List.of(items));
        when(mcpChat.stream(ROOM_ID, MEMBER_ID, QUESTION)).thenReturn(new AssistantStream(content, collector, ledger));
    }

    /**
     * 지표가 요청당 start 한 번, finish 한 번뿐이고 finish 의 상태가 기대와 같은지 확인한다.
     * start 와 finish 가 같은 접수 시각을 실어 보내는지, events 가 있으면 start 의 요청 식별자가 meta 의 requestId 와
     * 같은지도 본다.
     */
    private ChatMetricsResult verifySingleFinish(MetricsStatus expected, List<SseEvent> events) {
        ArgumentCaptor<UUID> started = ArgumentCaptor.forClass(UUID.class);
        ArgumentCaptor<Instant> acceptedAt = ArgumentCaptor.forClass(Instant.class);
        verify(metrics).start(started.capture(), eq(USER_MESSAGE_ID), acceptedAt.capture());
        if (events != null) {
            String metaRequestId = json.readTree(events.get(0).data()).get("requestId").asString();
            assertThat(started.getValue()).hasToString(metaRequestId);
        }
        ArgumentCaptor<ChatMetricsResult> finished = ArgumentCaptor.forClass(ChatMetricsResult.class);
        verify(metrics).finish(eq(started.getValue()), eq(USER_MESSAGE_ID), finished.capture());
        verifyNoMoreInteractions(metrics);
        assertThat(finished.getValue().status()).isEqualTo(expected);
        assertThat(finished.getValue().createdAt()).isEqualTo(acceptedAt.getValue());
        return finished.getValue();
    }

    private ChatMetricsResult verifySingleFinish(MetricsStatus expected) {
        return verifySingleFinish(expected, null);
    }

    /** error 이벤트로 끝난 요청은 FAILED 한 번이며, 클라이언트에 보낸 errorCode 와 같은 값을 남긴다. */
    private ChatMetricsResult verifySingleFailure(String errorCode, List<SseEvent> events) {
        ChatMetricsResult result = verifySingleFinish(MetricsStatus.FAILED, events);
        String sent = json.readTree(events.get(events.size() - 1).data()).get("errorCode").asString();
        assertThat(sent).isEqualTo(errorCode);
        assertThat(result.errorCode()).isEqualTo(errorCode);
        return result;
    }

    private ChatMessageResponse userMessage(String content) {
        return new ChatMessageResponse(
                USER_MESSAGE_ID, ROOM_ID, null, MessageRole.USER, content, json.createArrayNode(), Instant.now());
    }

    private ChatMessageResponse assistantMessage() {
        return new ChatMessageResponse(
                ASSISTANT_MESSAGE_ID, ROOM_ID, USER_MESSAGE_ID, MessageRole.ASSISTANT, "답변",
                json.createArrayNode(), Instant.now());
    }

    private SourceItem rulingItem() {
        return new SourceItem(SourceItem.TYPE_RULING, 3021L, "moel-labor-portal-ruling", "ruling-3021",
                "임금 지급 시기", "질의", "회시", "근로개선정책과-1234", "2019-05-20", 0.91);
    }

    private SourceItem faqItemWithoutOptionalFields() {
        return new SourceItem(SourceItem.TYPE_FAQ, 5L, SourceItem.FAQ_SOURCE_NAME, "faq-5",
                "연차 사용", "질문", "답변", null, null, 0.85);
    }

    private List<String> deltaTexts(List<SseEvent> events) {
        return events.stream()
                .filter(event -> "delta".equals(event.name()))
                .map(event -> json.readTree(event.data()).get("text").asString())
                .toList();
    }

    private void assertAiUnavailable(SseEvent event) {
        assertThat(event.name()).isEqualTo("error");
        JsonNode error = json.readTree(event.data());
        assertThat(error.propertyNames()).containsExactly("errorCode", "message", "actions");
        assertThat(error.get("errorCode").asString()).isEqualTo("AI_UNAVAILABLE");
        assertThat(error.get("message").asString()).isEqualTo("답변을 완료하지 못했습니다.");
        assertThat(error.get("actions").isArray()).isTrue();
        assertThat(error.get("actions")).isEmpty();
    }

    private void assertToolUnavailable(SseEvent event) {
        assertThat(event.name()).isEqualTo("error");
        JsonNode error = json.readTree(event.data());
        assertThat(error.propertyNames()).containsExactly("errorCode", "message", "actions");
        assertThat(error.get("errorCode").asString()).isEqualTo("TOOL_UNAVAILABLE");
        assertThat(error.get("message").asString()).isEqualTo("상담 자료를 조회하지 못해 답변하지 못했습니다.");
        assertThat(error.get("actions")).extracting(JsonNode::asString)
                .containsExactly("CONNECT_COUNSELOR", "ASK_BOARD");
    }
}
