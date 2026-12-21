package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.metrics.LlmCallUsage;
import com.ssafy.jilpungnodong.dto.metrics.LlmUsageSummary;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.ChatResponseMetadata;
import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.chat.metadata.Usage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.ChatOptions;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.model.tool.ToolCallingChatOptions;
import org.springframework.ai.support.UsageCalculator;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import reactor.core.publisher.Flux;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 가정 고정 테스트. 가짜 ChatModel 이 첫 라운드에서 도구 호출을, 둘째 라운드에서 본문과 마지막 사용량 조각을 흘려보낼 때
 * 실제 ChatClient 의 도구 루프 안에서 LlmUsageAdvisor 가 모델 호출마다 한 번씩 실행되고 원본(누적 전) 사용량을 보는지 확인한다.
 * 조각 모양은 OpenAiChatModel 이 실제로 내는 모양을 따른다. 사용량 없는 조각은 0 사용량이고, 사용량은 선택지가 빈 마지막 조각에 온다.
 */
class LlmUsageAdvisorTest {

    private static final String MODEL = "gpt-test";

    @Test
    @DisplayName("도구 루프의 라운드마다 advisor 가 한 번씩 실행되고 라운드별 원본 사용량을 기록한다")
    void recordsRawUsagePerModelCall() {
        ScriptedChatModel model = new ScriptedChatModel(
                toolCallRound(usage(8, 5)),
                answerRound(usage(20, 7), "안녕", "하세요")
        );

        Observed observed = run(model);

        assertThat(model.streamCalls()).isEqualTo(2);
        assertThat(observed.ledger.snapshot()).containsExactly(
                new LlmCallUsage(MODEL, 8, 5),
                new LlmCallUsage(MODEL, 20, 7)
        );
        LlmUsageSummary summary = LlmUsageSummary.of(observed.ledger.snapshot());
        assertThat(summary.callCount()).isEqualTo(2);
        assertThat(summary.inputTokens()).isEqualTo(28L);
        assertThat(summary.outputTokens()).isEqualTo(12L);
        assertThat(observed.text()).isEqualTo("안녕하세요");
    }

    @Test
    @DisplayName("루프 바깥에서 본 사용량은 누적값이라 advisor 위치와 값이 다르다")
    void outerStreamUsageIsCumulative() {
        ScriptedChatModel model = new ScriptedChatModel(
                toolCallRound(usage(8, 5)),
                answerRound(usage(20, 7), "안녕", "하세요")
        );

        Observed observed = run(model);

        Usage last = lastReportedUsage(observed.responses);
        assertThat(last.getPromptTokens()).isEqualTo(28);
        assertThat(last.getCompletionTokens()).isEqualTo(12);
    }

    @Test
    @DisplayName("둘째 라운드가 사용량을 주지 않으면 그 호출은 null 로 남고 요청 합계는 null 이다")
    void unreportedCallStaysNull() {
        ScriptedChatModel model = new ScriptedChatModel(
                toolCallRound(usage(8, 5)),
                answerRound(null, "안녕", "하세요")
        );

        Observed observed = run(model);

        assertThat(model.streamCalls()).isEqualTo(2);
        assertThat(observed.ledger.snapshot()).containsExactly(
                new LlmCallUsage(MODEL, 8, 5),
                new LlmCallUsage(MODEL, null, null)
        );
        LlmUsageSummary summary = LlmUsageSummary.of(observed.ledger.snapshot());
        assertThat(summary.callCount()).isEqualTo(2);
        assertThat(summary.inputTokens()).isNull();
        assertThat(summary.outputTokens()).isNull();
    }

    @Test
    @DisplayName("도구 없이 한 번에 끝나는 응답은 호출 하나를 기록한다")
    void singleCallWithoutTool() {
        ScriptedChatModel model = new ScriptedChatModel(answerRound(usage(11, 3), "답변"));

        Observed observed = run(model);

        assertThat(model.streamCalls()).isEqualTo(1);
        assertThat(observed.ledger.snapshot()).containsExactly(new LlmCallUsage(MODEL, 11, 3));
    }

    @Test
    @DisplayName("호출이 시작된 뒤 스트림이 오류로 끝나면 그 호출은 사용량 없이 남는다")
    void startedCallRemainsWhenStreamFails() {
        ScriptedChatModel model = new ScriptedChatModel(
                toolCallRound(usage(8, 5)),
                Flux.error(new IllegalStateException("boom"))
        );

        LlmUsageLedger ledger = new LlmUsageLedger();
        ChatClient client = ChatClient.create(model);

        assertThatThrownBy(() -> client.prompt()
                .user("질문")
                .tools(lookupTool())
                .advisors(new LlmUsageAdvisor(ledger))
                .stream()
                .chatResponse()
                .collectList()
                .block())
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("boom");

        assertThat(ledger.snapshot()).containsExactly(
                new LlmCallUsage(MODEL, 8, 5),
                new LlmCallUsage(null, null, null)
        );
    }

    @Test
    @DisplayName("지표 수집이 예외를 던져도 응답 조각은 그대로 흐르고 스트림은 정상 완료되며 이후 조각은 계속 기록한다")
    void streamCompletesWhenReportingThrows() {
        ChatResponse broken = mock(ChatResponse.class);
        when(broken.getMetadata()).thenThrow(new IllegalStateException("broken metadata"));
        ChatClientResponse brokenResponse = new ChatClientResponse(broken, Map.of());
        ChatClientResponse healthyResponse = new ChatClientResponse(chunk(List.of(), usage(11, 3)), Map.of());
        ChatClientRequest request = mock(ChatClientRequest.class);
        StreamAdvisorChain chain = mock(StreamAdvisorChain.class);
        when(chain.nextStream(request)).thenReturn(Flux.just(brokenResponse, healthyResponse));
        LlmUsageLedger ledger = new LlmUsageLedger();

        List<ChatClientResponse> emitted = new LlmUsageAdvisor(ledger).adviseStream(request, chain)
                .collectList()
                .block();

        assertThat(emitted).containsExactly(brokenResponse, healthyResponse);
        assertThat(ledger.snapshot()).containsExactly(new LlmCallUsage(MODEL, 11, 3));
    }

    private Observed run(ScriptedChatModel model) {
        LlmUsageLedger ledger = new LlmUsageLedger();
        List<ChatResponse> responses = ChatClient.create(model)
                .prompt()
                .user("질문")
                .tools(lookupTool())
                .advisors(new LlmUsageAdvisor(ledger))
                .stream()
                .chatResponse()
                .collectList()
                .block();
        return new Observed(ledger, responses);
    }

    private Usage lastReportedUsage(List<ChatResponse> responses) {
        Usage last = null;
        for (ChatResponse response : responses) {
            if (!UsageCalculator.isEmpty(response.getMetadata().getUsage())) {
                last = response.getMetadata().getUsage();
            }
        }
        assertThat(last).isNotNull();
        return last;
    }

    private static DefaultUsage usage(int input, int output) {
        return new DefaultUsage(input, output, input + output);
    }

    /** 첫 라운드. 도구 호출 조각 하나와 선택지가 빈 사용량 조각 하나를 낸다. */
    private static Flux<ChatResponse> toolCallRound(DefaultUsage usage) {
        AssistantMessage toolCall = AssistantMessage.builder()
                .content("")
                .toolCalls(List.of(new AssistantMessage.ToolCall("call-1", "function", "lookup", "{}")))
                .build();
        return Flux.just(
                chunk(List.of(new Generation(toolCall)), new DefaultUsage(0, 0, 0)),
                chunk(List.of(), usage)
        );
    }

    /** 본문 조각들과 선택지가 빈 마지막 사용량 조각을 낸다. usage 가 null 이면 마지막 조각을 내지 않는다. */
    private static Flux<ChatResponse> answerRound(DefaultUsage usage, String... texts) {
        List<ChatResponse> chunks = new ArrayList<>();
        for (String text : texts) {
            chunks.add(chunk(List.of(new Generation(new AssistantMessage(text))), new DefaultUsage(0, 0, 0)));
        }
        if (usage != null) {
            chunks.add(chunk(List.of(), usage));
        }
        return Flux.fromIterable(chunks);
    }

    private static ChatResponse chunk(List<Generation> generations, DefaultUsage usage) {
        return new ChatResponse(generations, ChatResponseMetadata.builder().model(MODEL).usage(usage).build());
    }

    private static ToolCallback lookupTool() {
        return new ToolCallback() {
            @Override
            public ToolDefinition getToolDefinition() {
                return ToolDefinition.builder()
                        .name("lookup")
                        .description("테스트용 조회 도구")
                        .inputSchema("{\"type\":\"object\",\"properties\":{}}")
                        .build();
            }

            @Override
            public String call(String toolInput) {
                return "{\"result\":\"ok\"}";
            }
        };
    }

    private record Observed(LlmUsageLedger ledger, List<ChatResponse> responses) {

        String text() {
            StringBuilder text = new StringBuilder();
            for (ChatResponse response : responses) {
                if (response.getResult() != null && response.getResult().getOutput().getText() != null) {
                    text.append(response.getResult().getOutput().getText());
                }
            }
            return text.toString();
        }
    }

    /** stream 호출마다 미리 정한 라운드를 차례로 돌려주는 가짜 모델. */
    private static final class ScriptedChatModel implements ChatModel {

        private final List<Flux<ChatResponse>> rounds;
        private final AtomicInteger streamCalls = new AtomicInteger();

        @SafeVarargs
        ScriptedChatModel(Flux<ChatResponse>... rounds) {
            this.rounds = List.of(rounds);
        }

        int streamCalls() {
            return streamCalls.get();
        }

        @Override
        public ChatResponse call(Prompt prompt) {
            throw new UnsupportedOperationException("스트리밍만 쓴다.");
        }

        @Override
        public Flux<ChatResponse> stream(Prompt prompt) {
            return rounds.get(streamCalls.getAndIncrement());
        }

        @Override
        public ChatOptions getOptions() {
            return ToolCallingChatOptions.builder().build();
        }
    }
}
