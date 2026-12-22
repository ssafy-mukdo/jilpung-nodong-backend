package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.entity.Member;
import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;
import com.ssafy.jilpungnodong.mapper.MemberMapper;
import com.ssafy.jilpungnodong.security.McpInternalToken;
import com.ssafy.jilpungnodong.security.McpInternalTokenFilter;
import com.ssafy.jilpungnodong.security.jwt.JwtTokenProvider;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.messages.ToolResponseMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.mcp.SyncMcpToolCallbackProvider;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.execution.ToolExecutionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import reactor.core.publisher.Flux;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static com.ssafy.jilpungnodong.support.SearchMatchFixtures.faq;
import static com.ssafy.jilpungnodong.support.SearchMatchFixtures.ruling;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 같은 JVM 의 /mcp 를 실제 MCP 클라이언트로 부르는 루프백 테스트. 검색 서비스, 소유자 확인, 회원 조회(MemberMapper)는 목으로,
 * 모델 호출은 대본 스텁(ScriptedChatModel)으로 바꾸고(DB, LLM, 임베딩 호출 없음) 나머지(보안 체인, MCP 서버, MCP 클라이언트,
 * 토큰 커스터마이저, ChatClient 도구 루프)는 실제로 쓴다.
 *
 * RANDOM_PORT 는 자기 자신 접속 주소를 프로퍼티로 미리 넣을 수 없어서 쓰지 못한다. 빈 포트를 먼저 골라 server.port 와
 * 접속 주소에 같이 넣는다. 테스트 yaml 이 main yaml 을 가리므로 필요한 MCP 설정은 이 클래스에서만 직접 준다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
class McpLoopbackIntegrationTest {

    private static final int PORT = freePort();

    private static final String INITIALIZE = """
            {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-03-26",\
            "capabilities":{},"clientInfo":{"name":"loopback-test","version":"1"}}}""";

    @DynamicPropertySource
    static void mcpProperties(DynamicPropertyRegistry registry) {
        registry.add("server.port", () -> PORT);
        registry.add("spring.ai.mcp.server.protocol", () -> "STREAMABLE");
        registry.add("spring.ai.mcp.client.initialized", () -> "false");
        registry.add("spring.ai.mcp.client.streamable-http.connections.self.url", () -> "http://localhost:" + PORT);
    }

    /**
     * 모델 호출만 대본으로 바꾼다(LLM 호출 없음). 기본 OpenAI ChatModel 은 더미 키로 만들어져 있어 쓰면 실제 호출이 나가므로,
     * 직접 만든 스텁을 대표 빈(@Primary)으로 두어 ChatClient.Builder 가 이것을 쓰게 한다.
     * 어시스턴트 빈은 기동 때 ChatClient 를 만들기 때문에 getOptions 같은 스텁 동작이 기동 시점에도 있어야 한다.
     */
    @TestConfiguration
    static class ScriptedModelConfig {

        @Bean
        @Primary
        ScriptedChatModel scriptedChatModel() {
            return new ScriptedChatModel();
        }
    }

    /**
     * 프롬프트에 도구 응답이 아직 없으면 search_cases 도구 호출을, 있으면 최종 답변 텍스트를 돌려준다.
     * 호출 횟수가 아니라 프롬프트 내용으로 가르므로 call 과 stream 어느 쪽으로 돌아도 같은 대본이다.
     */
    static class ScriptedChatModel implements ChatModel {

        static final String TOOL_ARGUMENTS = "{\"query\":\"연차 수당\",\"limit\":2}";
        static final List<String> FINAL_CHUNKS = List.of("연차를 쓰지 않으면 ", "수당을 받을 수 있습니다.");

        private final List<Prompt> prompts = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger callCount = new AtomicInteger();
        private final AtomicInteger streamCount = new AtomicInteger();

        @Override
        public ChatResponse call(Prompt prompt) {
            callCount.incrementAndGet();
            prompts.add(prompt);
            return hasToolResponse(prompt) ? finalAnswer(String.join("", FINAL_CHUNKS)) : toolCall();
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            streamCount.incrementAndGet();
            prompts.add(prompt);

            if (hasToolResponse(prompt)) {
                return Flux.fromIterable(FINAL_CHUNKS).map(ScriptedChatModel::finalAnswer);
            }
            return Flux.just(toolCall());
        }

        // ChatClient 가 기본 옵션을 복사해 요청 옵션을 만든다. 도구 호출 옵션이어야 도구 루프가 돈다.
        @Override
        public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().build();
        }

        List<Prompt> prompts() {
            synchronized (prompts) {
                return new ArrayList<>(prompts);
            }
        }

        int callCount() {
            return callCount.get();
        }

        int streamCount() {
            return streamCount.get();
        }

        void reset() {
            prompts.clear();
            callCount.set(0);
            streamCount.set(0);
        }

        private static boolean hasToolResponse(Prompt prompt) {
            return prompt.getInstructions().stream().anyMatch(ToolResponseMessage.class::isInstance);
        }

        private static ChatResponse toolCall() {
            AssistantMessage message = AssistantMessage.builder()
                    .content("")
                    .toolCalls(
                            List.of(new AssistantMessage.ToolCall("call-1", "function", "search_cases", TOOL_ARGUMENTS))
                    )
                    .build();
            return new ChatResponse(List.of(new Generation(message)));
        }

        private static ChatResponse finalAnswer(String text) {
            return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
        }
    }

    @MockitoBean CounselCaseSearchService counselCaseSearch;
    @MockitoBean RulingSearchService rulingSearch;
    @MockitoBean ChatRoomAccessService accessVerifier;
    // 사용자 JWT 를 JWT 체인이 인정하도록 회원이 있는 것처럼 보이게 한다(DB 에 의존하지 않는다).
    @MockitoBean MemberMapper members;

    @Autowired SyncMcpToolCallbackProvider provider;
    @Autowired McpInternalToken internalToken;
    @Autowired JwtTokenProvider jwt;
    @Autowired McpChatService assistant;
    @Autowired ScriptedChatModel model;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void resetModel() {
        model.reset();
    }

    @Test
    @DisplayName("토큰 없이 /mcp 를 부르면 401 이다")
    void withoutToken() throws Exception {
        assertThat(postInitialize(null).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("틀린 토큰으로 /mcp 를 부르면 401 이다")
    void wrongToken() throws Exception {
        assertThat(postInitialize("wrong-token").statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("맞는 토큰이면 /mcp 가 보안 체인을 통과한다")
    void rightToken() throws Exception {
        assertThat(postInitialize(internalToken.value()).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("기존 /api/v1 은 그대로 JWT 체인이 막아 인증 없이는 401 이다")
    void apiStillRequiresJwt() throws Exception {
        HttpResponse<String> response = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/api/v1/members/me"))
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertThat(response.statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("유효한 사용자 JWT 가 있어도 내부 토큰이 없으면 /mcp 는 401 이다")
    void userJwtWithoutInternalTokenIsRejected() throws Exception {
        when(members.findById(7L)).thenReturn(Member.create("user@example.com", "encoded", "테스트회원"));
        String bearer = "Bearer " + jwt.issue(7L, 0).accessToken();

        // 이 JWT 가 JWT 체인에서는 유효하다는 것을 먼저 확인한다(401 이 아니면 인증된 것). 아니면 아래 401 은 의미가 없다.
        HttpResponse<String> api = http.send(
                HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/api/v1/members/me"))
                        .header("Authorization", bearer)
                        .GET()
                        .build(),
                HttpResponse.BodyHandlers.ofString()
        );

        assertThat(api.statusCode()).isNotEqualTo(401);

        assertThat(postInitialize(null, bearer).statusCode()).isEqualTo(401);
        // 같은 JWT 에 내부 토큰만 더하면 통과한다. 위 401 이 내부 토큰이 없어서였다는 대조다.
        assertThat(postInitialize(internalToken.value(), bearer).statusCode()).isEqualTo(200);
    }

    @Test
    @DisplayName("MCP 클라이언트가 루프백으로 도구 두 개를 찾는다(이름에 접두사가 붙지 않는다)")
    void discoversTools() {
        assertThat(Arrays.stream(provider.getToolCallbacks()).map(c -> c.getToolDefinition().name()))
                .containsExactlyInAnyOrder("search_cases", "search_rulings");
    }

    @Test
    @DisplayName("모델에게 보이는 도구 입력 스키마에는 query/limit 만 있고 roomId, memberId, meta 는 없다")
    void toolSchemasHideTrustedParameters() {
        for (ToolCallback callback : provider.getToolCallbacks()) {
            String name = callback.getToolDefinition().name();
            String schema = callback.getToolDefinition().inputSchema();

            assertThat(schema).as(name).doesNotContain("roomId", "memberId", "meta", "Meta");
            JsonNode properties = JsonMapper.builder().build().readTree(schema).get("properties");
            assertThat(properties).as(name + " properties").isNotNull();
            assertThat(properties.propertyNames()).as(name + " property names")
                    .containsExactlyInAnyOrder("query", "limit");
        }
    }

    @Test
    @DisplayName("도구 루프 전체: 모델이 search_cases 를 고르면 루프백으로 실행되어 소유자 확인과 검색을 거치고, 결과가 모델에 돌아가 최종 답이 나온다")
    void toolLoopEndToEnd() {
        when(accessVerifier.isOwner(101L, 7L)).thenReturn(true);
        when(counselCaseSearch.search("연차 수당", 2)).thenReturn(List.of(
                faq(1L, "연차 수당", "연차를 쓰지 않으면 수당을 받을 수 있습니다.", 0.91),
                faq(2L, "연차 사용", "연차는 근로자가 청구한 시기에 줍니다.", 0.85)
        ));

        AssistantStream result = assistant.stream(101L, 7L, "연차 수당은 어떻게 받나요?");
        List<String> chunks = result.content().collectList().block(Duration.ofSeconds(60));

        // 최종 답변 텍스트가 도착했다(도구 호출 응답은 걸러져 사용자에게 흘러나오지 않는다).
        assertThat(chunks).isNotNull();
        assertThat(String.join("", chunks)).isEqualTo("연차를 쓰지 않으면 수당을 받을 수 있습니다.");

        // 소유자 확인은 정확히 이 방, 이 회원으로 한 번이다. toolContext 의 값이 _meta 를 거쳐 서버 도구까지 갔다는 뜻이다.
        verify(accessVerifier, times(1)).isOwner(101L, 7L);
        verifyNoMoreInteractions(accessVerifier);
        verify(counselCaseSearch, times(1)).search("연차 수당", 2);
        verify(rulingSearch, never()).search(anyString(), anyInt());
        assertThat(result.sources().snapshot()).extracting(SourceItem::type, SourceItem::id, SourceItem::sourceName)
                .containsExactly(tuple("FAQ", 1L, "faq"), tuple("FAQ", 2L, "faq"));

        // 모델은 두 번 불렸다(도구 호출 라운드, 최종 답변 라운드). 어느 경로(call, stream)인지는 스텁이 센다.
        List<Prompt> prompts = model.prompts();
        assertThat(prompts).hasSize(2);
        assertThat(model.callCount() + model.streamCount()).isEqualTo(2);

        // 첫 라운드: 모델이 받은 도구는 self 연결의 두 개뿐이고, roomId/memberId 는 toolContext 에만 있다.
        ToolCallingChatOptions firstOptions = (ToolCallingChatOptions) prompts.get(0).getOptions();
        assertThat(firstOptions.getToolCallbacks()).extracting(c -> c.getToolDefinition().name())
                .containsExactlyInAnyOrder("search_cases", "search_rulings");
        assertThat(firstOptions.getToolContext()).containsEntry("roomId", 101L).containsEntry("memberId", 7L);
        assertThat(prompts.get(0).getInstructions().stream().filter(ToolResponseMessage.class::isInstance)).isEmpty();

        // 둘째 라운드: 프롬프트에 도구 응답이 실려 있고, 응답 안에 검색 결과가 들어 있다.
        List<ToolResponseMessage> toolResponses = prompts.get(1).getInstructions().stream()
                .filter(ToolResponseMessage.class::isInstance)
                .map(ToolResponseMessage.class::cast)
                .toList();
        assertThat(toolResponses).hasSize(1);
        assertThat(toolResponses.get(0).getResponses()).singleElement().satisfies(response -> {
            assertThat(response.name()).isEqualTo("search_cases");
            assertThat(response.responseData()).contains("연차 수당").contains("연차는 근로자가 청구한 시기에 줍니다.");
        });
    }

    @Test
    @DisplayName("search_cases: toolContext 의 roomId/memberId 가 _meta 로 전달되어 소유자 확인에 쓰이고, 출처가 수집된다")
    void searchCasesThroughLoopback() {
        when(accessVerifier.isOwner(101L, 7L)).thenReturn(true);
        when(counselCaseSearch.search("연차 수당", 2)).thenReturn(List.of(
                faq(1L, "연차 수당", "연차를 쓰지 않으면 수당을 받을 수 있습니다.", 0.91),
                faq(2L, "연차 사용", "연차는 근로자가 청구한 시기에 줍니다.", 0.85)
        ));
        SourceCollector collector = new SourceCollector();

        String result = collecting("search_cases", collector).call(
                "{\"query\":\"연차 수당\",\"limit\":2}",
                context(101L, 7L)
        );

        // 클라이언트 콜백이 돌려주는 모양: content 배열이고, text 안에 SearchToolResult JSON 문자열이 들어 있다.
        assertThat(result).startsWith("[{").contains("\"text\":\"{\\\"items\\\":[");
        verify(accessVerifier).isOwner(101L, 7L);
        verify(counselCaseSearch).search("연차 수당", 2);
        assertThat(result).contains("연차 수당");
        // 기준값은 search.counsel-case-similarity-threshold(기본 0.70)이고, 문자열 안의 JSON 이라 따옴표가 이스케이프되어 있다.
        assertThat(result).contains("\\\"similarityThreshold\\\":0.7");
        assertThat(collector.snapshot()).extracting(SourceItem::type, SourceItem::id, SourceItem::sourceName)
                .containsExactly(tuple("FAQ", 1L, "faq"), tuple("FAQ", 2L, "faq"));
    }

    @Test
    @DisplayName("search_rulings: limit 을 생략하면 3 건, 질의회시 출처 이름과 문서번호가 그대로 수집된다")
    void searchRulingsThroughLoopback() {
        when(accessVerifier.isOwner(5L, 9L)).thenReturn(true);
        when(rulingSearch.search("해고 예고", 3)).thenReturn(List.of(
                ruling(30L, "해고 예고", "30일 전에 예고해야 합니다.", 0.77)
        ));
        SourceCollector collector = new SourceCollector();

        collecting("search_rulings", collector).call("{\"query\":\"해고 예고\"}", context(5L, 9L));

        verify(rulingSearch).search("해고 예고", 3);
        assertThat(collector.snapshot()).singleElement().satisfies(item -> {
            assertThat(item.type()).isEqualTo("RULING");
            assertThat(item.id()).isEqualTo(30L);
            assertThat(item.sourceName()).isEqualTo("moel-labor-portal-ruling");
            assertThat(item.docNo()).isEqualTo("근로기준정책과-30");
            assertThat(item.answeredAt()).isEqualTo("2024-03-15");
        });
    }

    @Test
    @DisplayName("소유자가 아니면 도구가 오류를 돌려줘 McpToolUnavailableException 으로 끝나고 검색은 하지 않으며 출처도 비어 있다")
    void notOwnerIsRejected() {
        when(accessVerifier.isOwner(101L, 8L)).thenReturn(false);
        SourceCollector collector = new SourceCollector();

        assertThatThrownBy(() -> collecting("search_cases", collector).call(
                "{\"query\":\"연차 수당\"}",
                context(101L, 8L)
        )).isInstanceOf(McpToolUnavailableException.class)
                .cause().isInstanceOf(ToolExecutionException.class)
                .hasMessageContaining("접근할 수 없어");

        verify(counselCaseSearch, never()).search(anyString(), anyInt());
        assertThat(collector.snapshot()).isEmpty();
    }

    @Test
    @DisplayName("roomId/memberId 를 넘기지 않으면 도구가 오류를 돌려줘 McpToolUnavailableException 으로 끝나고 소유자 확인도 하지 않는다")
    void missingMetaIsRejected() {
        SourceCollector collector = new SourceCollector();

        assertThatThrownBy(() -> collecting("search_cases", collector).call(
                "{\"query\":\"연차 수당\"}",
                new ToolContext(Map.of())
        )).isInstanceOf(McpToolUnavailableException.class)
                .hasCauseInstanceOf(ToolExecutionException.class);

        verify(accessVerifier, never()).isOwner(anyLong(), anyLong());
        verify(counselCaseSearch, never()).search(anyString(), anyInt());
    }

    private ToolCallback collecting(String toolName, SourceCollector collector) {
        ToolCallback callback = Arrays.stream(provider.getToolCallbacks())
                .filter(c -> c.getToolDefinition().name().equals(toolName))
                .findFirst().orElseThrow();
        return new CollectingToolCallback(callback, collector);
    }

    // 실제 서비스(McpChatService)가 toolContext 로 넘기는 것과 같은 모양이다. Long 은 와이어에서 Integer 가 될 수 있다.
    private static ToolContext context(long roomId, long memberId) {
        return new ToolContext(Map.of("roomId", roomId, "memberId", memberId));
    }

    private HttpResponse<String> postInitialize(String token) throws IOException, InterruptedException {
        return postInitialize(token, null);
    }

    private HttpResponse<String> postInitialize(String token, String bearer) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + PORT + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(INITIALIZE));
        if (token != null) {
            request.header(McpInternalTokenFilter.HEADER, token);
        }
        if (bearer != null) {
            request.header("Authorization", bearer);
        }

        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
