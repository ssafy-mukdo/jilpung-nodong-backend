package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.evaluation.EvaluationResult;
import com.ssafy.jilpungnodong.dto.search.SourceItem;
import com.ssafy.jilpungnodong.service.ModelPricingProperties.Rate;
import com.ssafy.jilpungnodong.service.decision.FaqAnswerDecisionClient;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** 저장된 토큰과 현재 단가로 답변 비교의 비용을 계산한다. */
@Component
public class EvaluationCostCalculator {

    private static final String CURRENCY = "USD";
    private static final int COST_SCALE = 8;

    private final ModelPricingProperties pricing;
    private final String answerModel;
    private final String embeddingModel;
    private final String decisionModel;

    @Autowired
    public EvaluationCostCalculator(
            ModelPricingProperties pricing,
            @Value("${spring.ai.openai.chat.model}") String answerModel,
            @Value("${spring.ai.openai.embedding.model}") String embeddingModel,
            FaqAnswerDecisionClient decisionClient
    ) {
        // 저장된 결과에는 판정 모델명이 없어, 현재 설정된 provider 의 모델명으로 계산한다.
        this(pricing, answerModel, embeddingModel, decisionClient.model());
    }

    EvaluationCostCalculator(
            ModelPricingProperties pricing, String answerModel, String embeddingModel, String decisionModel
    ) {
        this.pricing = pricing;
        this.answerModel = answerModel;
        this.embeddingModel = embeddingModel;
        this.decisionModel = decisionModel;
    }

    /**
     * 실패한 결과는 토큰이 있어도 비용을 계산하지 않는다. optimized 는 FAQ 라우팅을 거치는 실행 모드인지다.
     */
    public EvaluationResult.Cost cost(EvaluationResult result, boolean optimized) {
        if (result == null || result.status() == EvaluationResult.Status.FAILED) {
            return null;
        }

        EvaluationResult.Faq faq = result.faq();
        List<EvaluationResult.ModelCost> models = new ArrayList<>();
        // FAQ 를 채택한 결과는 답변 LLM 을 부르지 않았다.
        if (!SourceItem.TYPE_FAQ.equals(result.responseType())) {
            models.add(answerCost(result.inputTokens(), result.outputTokens()));
        }
        // 판정을 건너뛰었거나 후보가 없으면 호출이 0회다. 호출은 했지만 토큰을 보고받지 못한 경우와 다르다.
        // 횟수가 null 이면 판정이 예외로 끝나 모르는 것이므로 0회로 보지 않는다.
        if (faq != null && (faq.decisionCalls() == null || faq.decisionCalls() > 0)) {
            models.add(decisionCost(faq.decisionTokens()));
        }
        // optimized 인데 FAQ 지표가 없으면 검색이 예외로 끝난 것이다. 임베딩은 불렀을 수 있어 모르는 값으로 남긴다.
        if (faq != null || optimized) {
            models.add(embeddingCost(faq == null ? null : faq.embeddingTokens()));
        }

        // 항목별로 반올림한 값을 더해, 화면의 항목 합과 총합이 어긋나지 않게 한다.
        BigDecimal total = models.stream()
                .map(EvaluationResult.ModelCost::costUsd)
                .filter(Objects::nonNull)
                .reduce(BigDecimal::add)
                .orElse(null);
        boolean hasUnpricedModel = models.stream().anyMatch(model -> model.costUsd() == null);
        return new EvaluationResult.Cost(CURRENCY, total, hasUnpricedModel, List.copyOf(models));
    }

    /**
     * 어느 한쪽 총합이 없거나 일부만 반영됐거나(hasUnpricedModel) baseline 비용이 0이면 두 값 모두 null 이다.
     * 절감액은 음수일 수 있다.
     */
    Savings savings(EvaluationResult.Cost baseline, EvaluationResult.Cost optimized) {
        if (baseline == null || optimized == null
                || baseline.totalCostUsd() == null || optimized.totalCostUsd() == null
                || baseline.hasUnpricedModel() || optimized.hasUnpricedModel()
                || baseline.totalCostUsd().signum() == 0) {
            return new Savings(null, null);
        }
        BigDecimal saved = round(baseline.totalCostUsd().subtract(optimized.totalCostUsd()));
        return new Savings(saved, saved.doubleValue() / baseline.totalCostUsd().doubleValue() * 100);
    }

    private EvaluationResult.ModelCost answerCost(Long inputTokens, Long outputTokens) {
        Long totalTokens = inputTokens == null || outputTokens == null ? null : inputTokens + outputTokens;
        Rate rate = pricing.models().get(answerModel);
        BigDecimal cost = null;
        if (totalTokens != null && rate != null
                && rate.inputPerMillion() != null && rate.outputPerMillion() != null) {
            cost = round(amount(inputTokens, rate.inputPerMillion())
                    .add(amount(outputTokens, rate.outputPerMillion())));
        }
        return new EvaluationResult.ModelCost(
                EvaluationResult.Role.ANSWER, answerModel, inputTokens, outputTokens, totalTokens, cost);
    }

    // 판정 토큰은 입력과 출력을 나누지 않고 합계만 저장한다. 두 판정 모델(gemini-decision-1, jev-1.16.0)은
    // 출력이 과금되지 않으므로 합계에 입력 단가를 적용한다.
    private EvaluationResult.ModelCost decisionCost(Long totalTokens) {
        return new EvaluationResult.ModelCost(EvaluationResult.Role.DECISION, decisionModel,
                null, null, totalTokens, inputOnlyCost(decisionModel, totalTokens));
    }

    private EvaluationResult.ModelCost embeddingCost(Long tokens) {
        return new EvaluationResult.ModelCost(EvaluationResult.Role.EMBEDDING, embeddingModel,
                tokens, tokens == null ? null : 0L, tokens, inputOnlyCost(embeddingModel, tokens));
    }

    private BigDecimal inputOnlyCost(String model, Long tokens) {
        Rate rate = pricing.models().get(model);
        if (tokens == null || rate == null || rate.inputPerMillion() == null) {
            return null;
        }
        return round(amount(tokens, rate.inputPerMillion()));
    }

    private static BigDecimal amount(long tokens, BigDecimal perMillion) {
        return perMillion.multiply(BigDecimal.valueOf(tokens)).movePointLeft(6);
    }

    private static BigDecimal round(BigDecimal value) {
        return value.setScale(COST_SCALE, RoundingMode.HALF_UP);
    }

    record Savings(BigDecimal costSavedUsd, Double costReductionPct) {
    }
}
