package com.ssafy.jilpungnodong.controller;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.chat.ChatMessageResponse;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.entity.MessageRole;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;
import com.ssafy.jilpungnodong.service.ChatMessageService;
import com.ssafy.jilpungnodong.service.McpChatService;
import com.ssafy.jilpungnodong.service.SourceCollector;
import com.ssafy.jilpungnodong.support.SseTestSupport;
import com.ssafy.jilpungnodong.support.SseTestSupport.SseEvent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * MockMvc 가 흉내 내지 못하는 부분을 실제 Tomcat 으로 확인한다. 하나는 보안 필터 아래에서 ASYNC 디스패치가 막히지 않고
 * 정상 스트림이 done 으로 끝나는지이고, 다른 하나는 클라이언트가 연결을 끊으면 모델 구독을 취소하고 답변을 저장하지 않는지이다.
 */
@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.chat.stream-idle-timeout=30s",
                "app.chat.stream-max-duration=60s"
        })
class ChatStreamServerTest {

    private static final long MEMBER_ID = 7L;
    private static final long ROOM_ID = 1L;
    private static final long USER_MESSAGE_ID = 10L;
    private static final String QUESTION = "연차 수당은 어떻게 계산하나요?";

    @LocalServerPort int port;
    @Autowired JwtTokenProvider jwt;
    @Autowired ObjectMapper json;

    @MockitoBean MemberMapper members;
    @MockitoBean ChatMessageService chatMessages;
    @MockitoBean McpChatService mcpChat;

    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    @DisplayName("실제 서버에서도 보안 필터를 지나 SSE 로 흐르고 done 으로 끝나며 오류 JSON 이 덧붙지 않는다")
    void streamsThroughRealServerAndEndsWithDone() throws Exception {
        stubQuestion();
        when(mcpChat.stream(ROOM_ID, MEMBER_ID, QUESTION))
                .thenReturn(new AssistantStream(Flux.just("연차 수당은 ", "통상임금으로 계산합니다."), new SourceCollector()));
        when(chatMessages.createAssistantMessage(eq(MEMBER_ID), eq(ROOM_ID), eq(USER_MESSAGE_ID), anyString(), any()))
                .thenReturn(assistantMessage());

        HttpResponse<InputStream> response = post(token());
        String body;
        try (InputStream in = response.body()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        List<SseEvent> events = SseTestSupport.parse(body);
        assertThat(events).extracting(SseEvent::name).containsExactly("meta", "delta", "delta", "done");
        assertThat(body).doesNotContain("\"success\"");
        assertThat(json.readTree(events.get(3).data()).get("assistantMessageId").asLong()).isEqualTo(11L);
        verify(chatMessages).createAssistantMessage(
                eq(MEMBER_ID), eq(ROOM_ID), eq(USER_MESSAGE_ID), eq("연차 수당은 통상임금으로 계산합니다."), any());
    }

    @Test
    @DisplayName("실제 서버에서도 토큰이 없으면 Accept 가 text/event-stream 이어도 401 JSON 이다")
    void rejectsMissingTokenAsJson() throws Exception {
        HttpResponse<InputStream> response = post(null);
        String body;
        try (InputStream in = response.body()) {
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        assertThat(json.readTree(body).get("errorCode").asString()).isEqualTo("UNAUTHORIZED");
    }

    @Test
    @Timeout(30)
    @DisplayName("클라이언트가 연결을 끊으면 모델 구독을 취소하고 답변을 저장하지 않는다")
    void cancelsModelSubscriptionAndSavesNothingWhenClientDisconnects(CapturedOutput output) throws Exception {
        stubQuestion();
        CountDownLatch cancelled = new CountDownLatch(1);
        // 끊긴 연결은 다음 쓰기에서 드러나므로, 모델이 계속 조각을 내보내는 상황을 만든다.
        Flux<String> endless = Flux.interval(Duration.ofMillis(50))
                .map(i -> "조각" + i + " ")
                .doOnCancel(cancelled::countDown);
        when(mcpChat.stream(ROOM_ID, MEMBER_ID, QUESTION))
                .thenReturn(new AssistantStream(endless, new SourceCollector()));

        HttpResponse<InputStream> response = post(token());
        assertThat(response.statusCode()).isEqualTo(200);
        // meta 와 첫 delta 가 실제로 도착한 뒤에(event:delta 줄을 읽은 뒤에) 연결을 닫는다.
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            assertThat(readUntilDeltaEvent(reader)).as("delta event received before disconnect").isTrue();
        }

        assertThat(cancelled.await(10, TimeUnit.SECONDS)).as("model subscription cancelled after disconnect").isTrue();

        // 끊긴 연결에 대한 컨테이너 오류 통지가 ERROR 로그나 500 쓰기 시도로 번지지 않고 답변도 저장되지 않아야 한다.
        // 부재는 잠시 지켜봐야 알 수 있으므로 취소 뒤 짧은 유예 시간 동안 계속 성립하는지 본다.
        await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(5)).untilAsserted(() -> {
            assertThat(output.getAll())
                    .doesNotContain("Unexpected exception")
                    .doesNotContain("Failure in @ExceptionHandler");
            verify(chatMessages, never()).createAssistantMessage(anyLong(), anyLong(), anyLong(), anyString(), any());
        });
    }

    /** 줄 단위로 읽어 delta 이벤트 줄(콜론 뒤 공백 유무 모두)이 나오면 true, 스트림이 먼저 끝나면 false. */
    private boolean readUntilDeltaEvent(BufferedReader reader) throws IOException {
        String line;
        while ((line = reader.readLine()) != null) {
            if (line.startsWith("event:") && line.substring("event:".length()).trim().equals("delta")) {
                return true;
            }
        }
        return false;
    }

    private HttpResponse<InputStream> post(String token) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(
                        URI.create("http://localhost:" + port + "/api/v1/chat-rooms/" + ROOM_ID + "/messages"))
                .timeout(Duration.ofSeconds(20))
                .header("Accept", "text/event-stream")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        "{\"content\":\"" + QUESTION + "\"}", StandardCharsets.UTF_8));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream());
    }

    private String token() {
        when(members.findById(MEMBER_ID)).thenReturn(Member.create("user@example.com", "encoded", "테스트회원"));
        return jwt.issue(MEMBER_ID).accessToken();
    }

    private void stubQuestion() {
        when(chatMessages.createUserMessage(eq(MEMBER_ID), eq(ROOM_ID), any())).thenReturn(
                new ChatMessageResponse(USER_MESSAGE_ID, ROOM_ID, null, MessageRole.USER, QUESTION,
                        json.createArrayNode(), Instant.now()));
    }

    private ChatMessageResponse assistantMessage() {
        return new ChatMessageResponse(11L, ROOM_ID, USER_MESSAGE_ID, MessageRole.ASSISTANT, "답변",
                json.createArrayNode(), Instant.now());
    }
}
