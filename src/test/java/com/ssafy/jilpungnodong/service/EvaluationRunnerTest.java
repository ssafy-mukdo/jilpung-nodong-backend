package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.chat.AssistantStream;
import com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecision;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecisionStatus;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.FaqSearchResult;
import com.ssafy.jilpungnodong.exception.McpToolUnavailableException;
import com.ssafy.jilpungnodong.support.SearchMatchFixtures;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;

import static com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult.Role.ANSWER;
import static com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult.Role.DECISION;
import static com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult.Role.EMBEDDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EvaluationRunnerTest {

    private static final long ROOM_ID = 15L;
    private static final long MEMBER_ID = 7L;
    private static final String QUESTION = "취업특강 수료증을 어디에서 받나요?";

    private final FaqService faqService = mock(FaqService.class);
    private final FaqAnswerDecisionService faqDecision = mock(FaqAnswerDecisionService.class);
    private final McpChatService mcp = mock(McpChatService.class);
    private final ObjectProvider<McpChatService> mcpProvider = mock();
    private final ChatAnswerService answers = new ChatAnswerService(mcpProvider, faqService, faqDecision);
    private final EvaluationRunner runner = new EvaluationRunner(answers);
    private final EvaluationCostCalculator calculator = new EvaluationCostCalculator(
            new ModelPricingProperties(Map.of(
                    "gpt-4.1-mini", rate("0.40", "1.60"),
                    "text-embedding-3-small", rate("0.02", "0"),
                    "gemini-decision-1", rate("0.10", "0"))),
            "gpt-4.1-mini", "text-embedding-3-small", "gemini-decision-1");

    @Test
    void baselineCollectsAnswerChunksAndReportedModelTokensWithoutFaqRouting() {
        LlmUsageLedger usage = new LlmUsageLedger();
        usage.begin().reportTokens(100, 12);
        usage.begin().reportTokens(200, 5);
        stubLlm(Flux.just("수료증은 ", "담당자에게 문의하세요."), usage);

        EvaluationResult result = runner.run(ROOM_ID, MEMBER_ID, QUESTION, false);

        assertThat(result.status()).isEqualTo(EvaluationResult.Status.SUCCESS);
        assertThat(result.responseType()).isEqualTo("LLM");
        assertThat(result.answer()).isEqualTo("수료증은 담당자에게 문의하세요.");
        assertThat(result.llmCallCount()).isEqualTo(2);
        assertThat(result.inputTokens()).isEqualTo(300L);
        assertThat(result.outputTokens()).isEqualTo(17L);
        assertThat(result.faq()).isNull();
        verifyNoInteractions(faqService, faqDecision);
    }

    @Test
    void optimizedUsesAcceptedFaqAndRecordsTopCandidateSeparately() {
        FaqMatch top = SearchMatchFixtures.faq(11L, "취업특강 참석", "참석 안내", 0.95);
        FaqMatch accepted = SearchMatchFixtures.faq(12L, "수료증 발급", "발급 안내", 0.81);
        List<FaqMatch> candidates = List.of(top, accepted);
        when(faqService.search(QUESTION)).thenReturn(new FaqSearchResult(candidates, 14L));
        when(faqDecision.evaluate(QUESTION, candidates, null)).thenReturn(
                new FaqAnswerDecision(FaqAnswerDecisionStatus.ACCEPTED, accepted, null, null, 0, 242L, 0.91, 2));

        EvaluationResult result = runner.run(ROOM_ID, MEMBER_ID, QUESTION, true);

        assertThat(result.status()).isEqualTo(EvaluationResult.Status.SUCCESS);
        assertThat(result.responseType()).isEqualTo("FAQ");
        assertThat(result.answer()).isEqualTo("발급 안내");
        assertThat(result.sources()).singleElement().satisfies(source -> {
            assertThat(source.type()).isEqualTo("FAQ");
            assertThat(source.id()).isEqualTo(12L);
        });
        assertThat(result.llmCallCount()).isZero();
        assertThat(result.inputTokens()).isZero();
        assertThat(result.outputTokens()).isZero();
        assertThat(result.faq()).isEqualTo(new EvaluationResult.Faq(0.95, 12L, "ACCEPTED", 0.91, 2, 242L, 14L));
        verifyNoInteractions(mcpProvider, mcp);
    }

    @Test
    void optimizedFallsBackToLlmAndKeepsSkippedDecisionScoreUnmeasured() {
        FaqMatch top = SearchMatchFixtures.faq(11L, "취업특강 참석", "참석 안내", 0.62);
        List<FaqMatch> candidates = List.of(top);
        when(faqService.search(QUESTION)).thenReturn(new FaqSearchResult(candidates, 14L));
        when(faqDecision.evaluate(QUESTION, candidates, null)).thenReturn(
                new FaqAnswerDecision(FaqAnswerDecisionStatus.SKIPPED, null, null, null, 0, 0L, null, 0));
        LlmUsageLedger usage = new LlmUsageLedger();
        usage.begin();
        stubLlm(Flux.just("모델 답변"), usage);

        EvaluationResult result = runner.run(ROOM_ID, MEMBER_ID, QUESTION, true);

        assertThat(result.status()).isEqualTo(EvaluationResult.Status.SUCCESS);
        assertThat(result.responseType()).isEqualTo("LLM");
        assertThat(result.faq()).isEqualTo(new EvaluationResult.Faq(0.62, null, "SKIPPED", null, 0, 0L, 14L));
        assertThat(result.inputTokens()).isNull();
        assertThat(result.outputTokens()).isNull();
    }

    @Test
    void optimizedFallsBackToLlmAndLeavesEmbeddingCostUnknownWhenFaqSearchFails() {
        when(faqService.search(QUESTION)).thenThrow(new IllegalStateException("embedding failed"));
        LlmUsageLedger usage = new LlmUsageLedger();
        usage.begin().reportTokens(100, 12);
        stubLlm(Flux.just("모델 답변"), usage);

        EvaluationResult result = runner.run(ROOM_ID, MEMBER_ID, QUESTION, true);

        assertThat(result.status()).isEqualTo(EvaluationResult.Status.SUCCESS);
        assertThat(result.faq()).isNull();
        verifyNoInteractions(faqDecision);

        EvaluationResult.Cost cost = calculator.cost(result, true);
        assertThat(cost.models()).extracting(EvaluationResult.ModelCost::role).containsExactly(ANSWER, EMBEDDING);
        assertThat(cost.models().getFirst().costUsd()).isNotNull();
        assertThat(cost.models().getLast().costUsd()).isNull();
        assertThat(cost.hasUnpricedModel()).isTrue();
    }

    @Test
    void optimizedFallsBackToLlmAndLeavesDecisionCostUnknownWhenDecisionFails() {
        List<FaqMatch> candidates = List.of(SearchMatchFixtures.faq(11L, "취업특강 참석", "참석 안내", 0.62));
        when(faqService.search(QUESTION)).thenReturn(new FaqSearchResult(candidates, 14L));
        when(faqDecision.evaluate(QUESTION, candidates, null))
                .thenThrow(new IllegalStateException("decision failed"));
        LlmUsageLedger usage = new LlmUsageLedger();
        usage.begin().reportTokens(100, 12);
        stubLlm(Flux.just("모델 답변"), usage);

        EvaluationResult result = runner.run(ROOM_ID, MEMBER_ID, QUESTION, true);

        assertThat(result.status()).isEqualTo(EvaluationResult.Status.SUCCESS);
        assertThat(result.faq()).isEqualTo(new EvaluationResult.Faq(0.62, null, null, null, null, null, 14L));

        EvaluationResult.Cost cost = calculator.cost(result, true);
        assertThat(cost.models()).extracting(EvaluationResult.ModelCost::role)
                .containsExactly(ANSWER, DECISION, EMBEDDING);
        assertThat(cost.models().get(0).costUsd()).isNotNull();
        assertThat(cost.models().get(1).costUsd()).isNull();
        assertThat(cost.models().get(2).costUsd()).isNotNull();
        assertThat(cost.hasUnpricedModel()).isTrue();
    }

    @Test
    void failedStreamDiscardsPartialAnswerAndMapsWrappedToolError() {
        LlmUsageLedger usage = new LlmUsageLedger();
        usage.begin();
        RuntimeException failure = new IllegalStateException("wrapped", new McpToolUnavailableException("offline", null));
        stubLlm(Flux.concat(Flux.just("부분 답변"), Flux.error(failure)), usage);

        EvaluationResult result = runner.run(ROOM_ID, MEMBER_ID, QUESTION, false);

        assertThat(result.status()).isEqualTo(EvaluationResult.Status.FAILED);
        assertThat(result.errorCode()).isEqualTo("TOOL_UNAVAILABLE");
        assertThat(result.answer()).isNull();
        assertThat(result.sources()).isEmpty();
        assertThat(result.llmCallCount()).isEqualTo(1);
        assertThat(result.inputTokens()).isNull();
    }

    @Test
    void timeoutCancelsStreamEvenAfterAChunkArrives() throws InterruptedException {
        CountDownLatch cancelled = new CountDownLatch(1);
        stubLlm(Flux.concat(Flux.just("부분 답변"), Flux.<String>never()).doOnCancel(cancelled::countDown),
                new LlmUsageLedger());
        EvaluationRunner boundedRunner = new EvaluationRunner(answers, Duration.ofMillis(250));

        EvaluationResult result = assertTimeout(Duration.ofSeconds(2),
                () -> boundedRunner.run(ROOM_ID, MEMBER_ID, QUESTION, false));

        assertThat(result.status()).isEqualTo(EvaluationResult.Status.FAILED);
        assertThat(result.errorCode()).isEqualTo("AI_UNAVAILABLE");
        assertThat(result.answer()).isNull();
        assertThat(cancelled.await(1, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void timeoutIncludesBlockingFaqPreparation() {
        CountDownLatch release = new CountDownLatch(1);
        when(faqService.search(QUESTION)).thenAnswer(invocation -> {
            try {
                release.await(4, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return new FaqSearchResult(List.of(), null);
        });
        EvaluationRunner boundedRunner = new EvaluationRunner(answers, Duration.ofMillis(250));

        try {
            EvaluationResult result = assertTimeout(Duration.ofSeconds(2),
                    () -> boundedRunner.run(ROOM_ID, MEMBER_ID, QUESTION, true));

            assertThat(result.status()).isEqualTo(EvaluationResult.Status.FAILED);
            assertThat(result.errorCode()).isEqualTo("AI_UNAVAILABLE");
            verifyNoInteractions(mcp);
        } finally {
            release.countDown();
        }
    }

    private static ModelPricingProperties.Rate rate(String input, String output) {
        return new ModelPricingProperties.Rate(new BigDecimal(input), new BigDecimal(output));
    }

    private void stubLlm(Flux<String> content, LlmUsageLedger usage) {
        when(mcpProvider.getIfAvailable()).thenReturn(mcp);
        when(mcp.stream(ROOM_ID, MEMBER_ID, QUESTION))
                .thenReturn(new AssistantStream(content, new SourceCollector(), usage));
    }
}
