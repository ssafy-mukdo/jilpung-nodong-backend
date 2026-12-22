package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecision;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecisionStatus;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerScores;
import com.ssafy.jilpungnodong.dto.faq.FaqRoutingMetrics;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.service.decision.FaqAnswerDecisionClient;

import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FaqAnswerDecisionServiceTest {

    private static final String QUESTION = "육아휴직 급여 신청 기한이 언제인가요?";
    private static final double MINIMUM_SIMILARITY = 0.55;

    private final FaqAnswerDecisionClient client = mock(FaqAnswerDecisionClient.class);
    private final FaqAnswerDecisionService service = new FaqAnswerDecisionService(client, 0.9, 0.1, MINIMUM_SIMILARITY);

    @Test
    @DisplayName("1위 유사도가 기준 미만이면 판정 client 를 부르지 않고 SKIPPED 로 돌아온다")
    void skipsDecisionWhenTopSimilarityIsBelowMinimum() {
        FaqMatch top = candidate(0.54);
        FaqMatch second = candidate(0.50);

        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(top, second), null);

        verifyNoInteractions(client);
        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.SKIPPED);
        assertThat(decision.selectedFaq()).isNull();
        assertThat(decision.selectedScores()).isNull();
        assertThat(decision.calls()).isZero();
        assertThat(decision.totalTokens()).isZero();
        assertThat(decision.score()).isNull();
        assertThat(decision.model()).isNull();
        assertThat(decision.latencyMillis()).isZero();
    }

    @Test
    @DisplayName("1위 유사도가 기준과 같으면 건너뛰지 않고 판정한다")
    void evaluatesWhenTopSimilarityEqualsMinimum() {
        FaqMatch top = candidate(MINIMUM_SIMILARITY);
        when(client.score(QUESTION, top, null)).thenReturn(Optional.of(new FaqAnswerScores(0.3, 0.4, 50L)));

        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(top), null);

        verify(client, times(1)).score(QUESTION, top, null);
        assertThat(decision.status()).isNotEqualTo(FaqAnswerDecisionStatus.SKIPPED);
        assertThat(decision.calls()).isEqualTo(1);
        assertThat(decision.totalTokens()).isEqualTo(50L);
    }

    @Test
    @DisplayName("1위만 기준 이상이면 기준 미만인 2위와 3위도 순서대로 판정한다")
    void evaluatesLowerCandidatesBelowMinimumWhenTopPassesGate() {
        FaqMatch top = candidate(0.60);
        FaqMatch second = candidate(0.50);
        FaqMatch third = candidate(0.40);
        when(client.score(QUESTION, top, null)).thenReturn(Optional.of(new FaqAnswerScores(0.30, 0.40, 50L)));
        when(client.score(QUESTION, second, null)).thenReturn(Optional.of(new FaqAnswerScores(0.30, 0.40, 50L)));
        when(client.score(QUESTION, third, null)).thenReturn(Optional.of(new FaqAnswerScores(0.30, 0.40, 50L)));

        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(top, second, third), null);

        verify(client, times(1)).score(QUESTION, top, null);
        verify(client, times(1)).score(QUESTION, second, null);
        verify(client, times(1)).score(QUESTION, third, null);
        verify(client, times(3)).score(any(), any(), any());
        assertThat(decision.status()).isNotEqualTo(FaqAnswerDecisionStatus.SKIPPED);
        assertThat(decision.calls()).isEqualTo(3);
        assertThat(decision.totalTokens()).isEqualTo(150L);
    }

    @Test
    @DisplayName("1위 유사도가 기준 이상이고 점수가 채택 기준 이상이면 채택한다")
    void acceptsWhenAboveMinimumAndScoreReachesAcceptanceThreshold() {
        FaqMatch top = candidate(0.80);
        when(client.score(QUESTION, top, null)).thenReturn(Optional.of(new FaqAnswerScores(0.90, 0.95, 120L)));

        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(top), null);

        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.ACCEPTED);
        assertThat(decision.selectedFaq()).isSameAs(top);
        assertThat(decision.score()).isEqualTo(0.90);
        assertThat(decision.calls()).isEqualTo(1);
        assertThat(decision.totalTokens()).isEqualTo(120L);
    }

    @Test
    @DisplayName("기준을 넘겨도 점수가 채택 기준 미만이면 채택하지 않는다")
    void doesNotAcceptWhenScoreIsBelowAcceptanceThreshold() {
        FaqMatch top = candidate(0.80);
        when(client.score(QUESTION, top, null)).thenReturn(Optional.of(new FaqAnswerScores(0.89, 0.95, 120L)));

        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(top), null);

        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.UNDETERMINED);
        assertThat(decision.selectedFaq()).isNull();
    }

    @Test
    @DisplayName("기본값(-1.0)에서는 낮은 유사도도 판정을 부른다")
    void defaultMinimumSimilarityDisablesGate() {
        FaqAnswerDecisionService gateOff = new FaqAnswerDecisionService(client, 0.9, 0.1, -1.0);
        FaqMatch top = candidate(-0.3);
        when(client.score(QUESTION, top, null)).thenReturn(Optional.of(new FaqAnswerScores(0.0, 0.0, 10L)));

        FaqAnswerDecision decision = gateOff.evaluate(QUESTION, List.of(top), null);

        verify(client, times(1)).score(QUESTION, top, null);
        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.REJECTED);
        assertThat(decision.calls()).isEqualTo(1);
    }

    @Test
    @DisplayName("설정이 없으면 게이트가 꺼지고, 설정하면 그 값으로 건너뛴다")
    void springBindsMinimumSimilarityAndDefaultsToGateOff() {
        FaqMatch low = candidate(0.30);
        when(client.score(any(), any(), any())).thenReturn(Optional.of(new FaqAnswerScores(0.0, 0.0, 10L)));
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory().setConversionService(
                        ApplicationConversionService.getSharedInstance()))
                .withBean(FaqAnswerDecisionClient.class, () -> client)
                .withUserConfiguration(FaqAnswerDecisionService.class);

        runner.run(context -> {
            FaqAnswerDecision decision = context.getBean(FaqAnswerDecisionService.class)
                    .evaluate(QUESTION, List.of(low), null);
            assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.REJECTED);
        });
        verify(client, times(1)).score(QUESTION, low, null);

        runner.withPropertyValues("faq.decision.minimum-similarity=0.55").run(context -> {
            FaqAnswerDecision decision = context.getBean(FaqAnswerDecisionService.class)
                    .evaluate(QUESTION, List.of(low), null);
            assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.SKIPPED);
        });
        verify(client, times(1)).score(QUESTION, low, null);
    }

    @Test
    @DisplayName("후보가 없으면 기존처럼 REJECTED 이고 판정을 부르지 않는다")
    void emptyCandidatesStayRejected() {
        FaqAnswerDecision decision = service.evaluate(QUESTION, List.of(), null);

        verify(client, never()).score(any(), any(), any());
        assertThat(decision.status()).isEqualTo(FaqAnswerDecisionStatus.REJECTED);
        assertThat(decision.calls()).isZero();
    }

    @ParameterizedTest
    @ValueSource(doubles = {-1.01, 1.01, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY})
    @DisplayName("기준이 -1~1 밖이면 생성할 때 예외가 난다")
    void rejectsMinimumSimilarityOutOfRange(double minimumSimilarity) {
        assertThatThrownBy(() -> new FaqAnswerDecisionService(client, 0.9, 0.1, minimumSimilarity))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("faq.decision.minimum-similarity");
    }

    @ParameterizedTest
    @ValueSource(doubles = {-1.0, 0.0, 1.0})
    @DisplayName("기준이 -1~1 경계값이면 생성된다")
    void acceptsMinimumSimilarityAtBounds(double minimumSimilarity) {
        assertThat(new FaqAnswerDecisionService(client, 0.9, 0.1, minimumSimilarity)).isNotNull();
    }

    @Test
    @DisplayName("범위 밖 설정값이면 Spring 기동이 실패한다")
    void springFailsToStartWithOutOfRangeMinimumSimilarity() {
        new ApplicationContextRunner()
                .withInitializer(context -> context.getBeanFactory().setConversionService(
                        ApplicationConversionService.getSharedInstance()))
                .withBean(FaqAnswerDecisionClient.class, () -> client)
                .withUserConfiguration(FaqAnswerDecisionService.class)
                .withPropertyValues("faq.decision.minimum-similarity=1.5")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    @DisplayName("건너뛴 요청의 지표 faq_similarity 는 후보 1위의 벡터 유사도이고 판정 호출은 0 이다")
    void skippedRoutingMetricsKeepTopSimilarity() {
        FaqMatch top = candidate(0.42);
        FaqMatch second = candidate(0.40);
        List<FaqMatch> candidates = List.of(top, second);

        FaqRoutingMetrics metrics = FaqRoutingMetrics.of(
                14L, service.evaluate(QUESTION, candidates, null), candidates);

        assertThat(metrics.status()).isEqualTo(FaqAnswerDecisionStatus.SKIPPED);
        assertThat(metrics.score()).isEqualTo(0.42);
        assertThat(metrics.embeddingTokens()).isEqualTo(14L);
        assertThat(metrics.decisionCalls()).isZero();
        assertThat(metrics.decisionTokens()).isZero();
    }

    @Test
    @DisplayName("판정을 부른 요청의 지표 faq_similarity 는 기존처럼 판정 점수이다")
    void evaluatedRoutingMetricsKeepDecisionScore() {
        FaqMatch top = candidate(0.80);
        when(client.score(QUESTION, top, null)).thenReturn(Optional.of(new FaqAnswerScores(0.93, 0.97, 120L)));
        List<FaqMatch> candidates = List.of(top);

        FaqRoutingMetrics metrics = FaqRoutingMetrics.of(
                14L, service.evaluate(QUESTION, candidates, null), candidates);

        assertThat(metrics.status()).isEqualTo(FaqAnswerDecisionStatus.ACCEPTED);
        assertThat(metrics.score()).isEqualTo(0.93);
        assertThat(metrics.decisionCalls()).isEqualTo(1);
        assertThat(metrics.decisionTokens()).isEqualTo(120L);
    }

    private FaqMatch candidate(double similarity) {
        FaqMatch candidate = mock(FaqMatch.class);
        when(candidate.getSimilarity()).thenReturn(similarity);
        when(candidate.getQuestion()).thenReturn("질문");
        when(candidate.getAnswer()).thenReturn("답");
        return candidate;
    }
}
