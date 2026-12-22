package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult;
import com.ssafy.jilpungnodong.exception.ErrorCode;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult.Role.ANSWER;
import static com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult.Role.DECISION;
import static com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult.Role.EMBEDDING;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

class EvaluationCostCalculatorTest {

    private static final String ANSWER_MODEL = "gpt-4.1-mini";
    private static final String EMBEDDING_MODEL = "text-embedding-3-small";
    private static final String DECISION_MODEL = "gemini-decision-1";
    private static final Map<String, ModelPricingProperties.Rate> RATES = Map.of(
            ANSWER_MODEL, rate("0.40", "1.60"),
            EMBEDDING_MODEL, rate("0.02", "0"),
            DECISION_MODEL, rate("0.10", "0"));

    private final EvaluationCostCalculator calculator = calculator(RATES);

    @Test
    void chargesOnlyTheAnswerModelForABaselineResult() {
        EvaluationResult.Cost cost = calculator.cost(result("LLM", 1830L, 412L, null), false);

        assertThat(cost.currency()).isEqualTo("USD");
        assertThat(cost.totalCostUsd()).isEqualTo(usd("0.00139120"));
        assertThat(cost.hasUnpricedModel()).isFalse();
        assertThat(cost.models()).containsExactly(new EvaluationResult.ModelCost(
                ANSWER, ANSWER_MODEL, 1830L, 412L, 2242L, usd("0.00139120")));
    }

    @Test
    void omitsTheAnswerModelWhenTheFaqIsAccepted() {
        EvaluationResult.Cost cost = calculator.cost(result("FAQ", 0L, 0L, faq("ACCEPTED", 1, 310L, 96L)), true);

        assertThat(cost.models()).containsExactly(
                new EvaluationResult.ModelCost(DECISION, DECISION_MODEL, null, null, 310L, usd("0.00003100")),
                new EvaluationResult.ModelCost(EMBEDDING, EMBEDDING_MODEL, 96L, 0L, 96L, usd("0.00000192")));
        assertThat(cost.totalCostUsd()).isEqualTo(usd("0.00003292"));
        assertThat(cost.hasUnpricedModel()).isFalse();
    }

    @Test
    void listsAllThreeRolesInOrderWhenTheFaqIsRejected() {
        EvaluationResult.Cost cost = calculator.cost(result("LLM", 1830L, 412L, faq("REJECTED", 3, 930L, 96L)), true);

        assertThat(cost.models()).extracting(EvaluationResult.ModelCost::role)
                .containsExactly(ANSWER, DECISION, EMBEDDING);
        assertThat(cost.totalCostUsd()).isEqualTo(usd("0.00148612"));
    }

    @Test
    void omitsTheDecisionModelWhenItWasNotCalled() {
        for (EvaluationResult.Faq faq : List.of(
                faq("SKIPPED", 0, 0L, 96L), faq("REJECTED", 0, null, 96L))) {
            EvaluationResult.Cost cost = calculator.cost(result("LLM", 1830L, 412L, faq), true);

            assertThat(cost.models()).extracting(EvaluationResult.ModelCost::role)
                    .containsExactly(ANSWER, EMBEDDING);
            assertThat(cost.hasUnpricedModel()).isFalse();
        }
    }

    @Test
    void marksTheDecisionUnknownWhenTheCallCountIsUnknown() {
        EvaluationResult.Cost cost = calculator.cost(result("LLM", 1830L, 412L, faq(null, null, null, 96L)), true);

        assertThat(cost.models()).extracting(EvaluationResult.ModelCost::role)
                .containsExactly(ANSWER, DECISION, EMBEDDING);
        assertThat(cost.models().get(1)).isEqualTo(
                new EvaluationResult.ModelCost(DECISION, DECISION_MODEL, null, null, null, null));
        assertThat(cost.hasUnpricedModel()).isTrue();
        assertThat(cost.totalCostUsd()).isEqualTo(usd("0.00139312"));
    }

    @Test
    void marksTheEmbeddingUnknownWhenAnOptimizedResultHasNoFaqMetrics() {
        EvaluationResult.Cost cost = calculator.cost(result("LLM", 1830L, 412L, null), true);

        assertThat(cost.models()).extracting(EvaluationResult.ModelCost::role)
                .containsExactly(ANSWER, EMBEDDING);
        assertThat(cost.models().getLast()).isEqualTo(
                new EvaluationResult.ModelCost(EMBEDDING, EMBEDDING_MODEL, null, null, null, null));
        assertThat(cost.hasUnpricedModel()).isTrue();
        assertThat(cost.totalCostUsd()).isEqualTo(usd("0.00139120"));
    }

    @Test
    void pricesTheJevDecisionModelAtItsInputRate() {
        EvaluationResult.Cost cost = new EvaluationCostCalculator(
                new ModelPricingProperties(Map.of(
                        EMBEDDING_MODEL, rate("0.02", "0"), "jev-1.16.0", rate("0.042", "0"))),
                ANSWER_MODEL, EMBEDDING_MODEL, "jev-1.16.0")
                .cost(result("FAQ", 0L, 0L, faq("ACCEPTED", 1, 1000L, 96L)), true);

        assertThat(cost.models().getFirst()).isEqualTo(new EvaluationResult.ModelCost(
                DECISION, "jev-1.16.0", null, null, 1000L, usd("0.00004200")));
    }

    @Test
    void leavesUnreportedTokensOutOfTheTotal() {
        EvaluationResult.Cost cost = calculator.cost(result("FAQ", 0L, 0L, faq("UNDETERMINED", 1, null, 96L)), true);

        assertThat(cost.models().getFirst()).isEqualTo(
                new EvaluationResult.ModelCost(DECISION, DECISION_MODEL, null, null, null, null));
        assertThat(cost.hasUnpricedModel()).isTrue();
        assertThat(cost.totalCostUsd()).isEqualTo(usd("0.00000192"));

        EvaluationResult.ModelCost embedding = calculator
                .cost(result("FAQ", 0L, 0L, faq("ACCEPTED", 1, 310L, null)), true)
                .models().getLast();
        assertThat(embedding).isEqualTo(
                new EvaluationResult.ModelCost(EMBEDDING, EMBEDDING_MODEL, null, null, null, null));
    }

    @Test
    void doesNotPriceAModelWithoutARate() {
        EvaluationResult.Cost cost = calculator(Map.of(EMBEDDING_MODEL, rate("0.02", "0")))
                .cost(result("LLM", 1830L, 412L, faq("REJECTED", 1, 310L, 96L)), true);

        assertThat(cost.models()).extracting(EvaluationResult.ModelCost::role, EvaluationResult.ModelCost::costUsd)
                .containsExactly(tuple(ANSWER, null), tuple(DECISION, null), tuple(EMBEDDING, usd("0.00000192")));
        assertThat(cost.hasUnpricedModel()).isTrue();
        assertThat(cost.totalCostUsd()).isEqualTo(usd("0.00000192"));
    }

    @Test
    void requiresTheOutputRateOnlyForTheAnswerModel() {
        EvaluationResult.Cost cost = calculator(Map.of(
                ANSWER_MODEL, rate("0.40", null),
                EMBEDDING_MODEL, rate("0.02", null),
                DECISION_MODEL, rate("0.10", null)))
                .cost(result("LLM", 1830L, 412L, faq("REJECTED", 1, 310L, 96L)), true);

        assertThat(cost.models()).extracting(EvaluationResult.ModelCost::role, EvaluationResult.ModelCost::costUsd)
                .containsExactly(tuple(ANSWER, null), tuple(DECISION, usd("0.00003100")),
                        tuple(EMBEDDING, usd("0.00000192")));
    }

    @Test
    void hasNoTotalWhenEveryItemIsUnknown() {
        for (EvaluationResult result : List.of(
                result("LLM", null, 412L, null), result("LLM", 1830L, null, null))) {
            EvaluationResult.Cost cost = calculator.cost(result, false);

            assertThat(cost.models().getFirst().totalTokens()).isNull();
            assertThat(cost.models().getFirst().costUsd()).isNull();
            assertThat(cost.totalCostUsd()).isNull();
            assertThat(cost.hasUnpricedModel()).isTrue();
        }
    }

    @Test
    void hasNoCostForAFailedResult() {
        EvaluationResult failed = new EvaluationResult(EvaluationResult.Status.FAILED, null, null, List.of(), 50L,
                1, 1830L, 412L, faq("REJECTED", 1, 310L, 96L), "AI_UNAVAILABLE", null);

        assertThat(calculator.cost(failed, true)).isNull();
        assertThat(calculator.cost(EvaluationResult.failure(ErrorCode.AI_UNAVAILABLE, 50L), true)).isNull();
        assertThat(calculator.cost(null, false)).isNull();
    }

    @Test
    void roundsEachItemHalfUpBeforeAddingThem() {
        // 2.5e-8 은 HALF_EVEN 이면 0.00000002 가 된다.
        EvaluationResult.Cost boundary = calculator(Map.of(ANSWER_MODEL, rate("0.025", "0")))
                .cost(result("LLM", 1L, 0L, null), false);
        assertThat(boundary.totalCostUsd()).isEqualTo(usd("0.00000003"));

        // 5e-9 두 건은 각각 반올림해 0.00000002 가 된다. 합친 뒤 반올림하면 0.00000001 이다.
        EvaluationResult.Cost sum = calculator(Map.of(
                EMBEDDING_MODEL, rate("0.005", "0"), DECISION_MODEL, rate("0.005", "0")))
                .cost(result("FAQ", 0L, 0L, faq("ACCEPTED", 1, 1L, 1L)), true);
        assertThat(sum.totalCostUsd()).isEqualTo(usd("0.00000002"));
    }

    @Test
    void comparesTheSavedCostWithTheBaseline() {
        EvaluationCostCalculator.Savings saved = calculator.savings(total("0.00100000"), total("0.00025000"));
        assertThat(saved.costSavedUsd()).isEqualTo(usd("0.00075000"));
        assertThat(saved.costReductionPct()).isCloseTo(75.0, within(1e-9));

        EvaluationCostCalculator.Savings increased = calculator.savings(total("0.00100000"), total("0.00125000"));
        assertThat(increased.costSavedUsd()).isEqualTo(usd("-0.00025000"));
        assertThat(increased.costReductionPct()).isCloseTo(-25.0, within(1e-9));
    }

    @Test
    void hasNoSavingsWithoutBothTotalsAndANonzeroBaseline() {
        EvaluationCostCalculator.Savings none = new EvaluationCostCalculator.Savings(null, null);

        assertThat(calculator.savings(total("0.00000000"), total("0.00025000"))).isEqualTo(none);
        assertThat(calculator.savings(total(null), total("0.00025000"))).isEqualTo(none);
        assertThat(calculator.savings(total("0.00100000"), total(null))).isEqualTo(none);
        assertThat(calculator.savings(null, total("0.00025000"))).isEqualTo(none);
        assertThat(calculator.savings(total("0.00100000"), null)).isEqualTo(none);
    }

    @Test
    void hasNoSavingsWhenEitherTotalIsOnlyPartlyPriced() {
        EvaluationCostCalculator.Savings none = new EvaluationCostCalculator.Savings(null, null);

        // 답변 토큰을 모르면 총합에는 판정과 임베딩만 남는다.
        EvaluationResult.Cost optimized = calculator.cost(
                result("LLM", null, 412L, faq("REJECTED", 1, 310L, 96L)), true);
        assertThat(optimized.hasUnpricedModel()).isTrue();
        assertThat(optimized.totalCostUsd()).isEqualTo(usd("0.00003292"));
        assertThat(calculator.savings(total("0.00100000"), optimized)).isEqualTo(none);

        EvaluationResult.Cost baseline = new EvaluationResult.Cost("USD", usd("0.00100000"), true, List.of());
        assertThat(calculator.savings(baseline, total("0.00025000"))).isEqualTo(none);
    }

    private static EvaluationCostCalculator calculator(Map<String, ModelPricingProperties.Rate> rates) {
        return new EvaluationCostCalculator(
                new ModelPricingProperties(rates), ANSWER_MODEL, EMBEDDING_MODEL, DECISION_MODEL);
    }

    private static ModelPricingProperties.Rate rate(String input, String output) {
        return new ModelPricingProperties.Rate(usd(input), usd(output));
    }

    private static BigDecimal usd(String value) {
        return value == null ? null : new BigDecimal(value);
    }

    private static EvaluationResult.Cost total(String totalCostUsd) {
        return new EvaluationResult.Cost("USD", usd(totalCostUsd), totalCostUsd == null, List.of());
    }

    private static EvaluationResult result(
            String responseType, Long inputTokens, Long outputTokens, EvaluationResult.Faq faq
    ) {
        return new EvaluationResult(EvaluationResult.Status.SUCCESS, responseType, "답변", List.of(), 100L,
                1, inputTokens, outputTokens, faq, null, null);
    }

    private static EvaluationResult.Faq faq(
            String decisionStatus, Integer decisionCalls, Long decisionTokens, Long embeddingTokens
    ) {
        return new EvaluationResult.Faq(
                0.7, null, decisionStatus, null, decisionCalls, decisionTokens, embeddingTokens);
    }
}
