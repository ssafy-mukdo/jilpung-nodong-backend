package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecision;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerDecisionStatus;
import com.ssafy.jilpungnodong.dto.faq.FaqAnswerScores;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.service.decision.FaqAnswerDecisionClient;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class FaqAnswerDecisionService {

    private final FaqAnswerDecisionClient client;
    private final double acceptanceThreshold;
    private final double rejectionThreshold;
    private final double minimumSimilarity;

    public FaqAnswerDecisionService(
            FaqAnswerDecisionClient client,
            @Value("${faq.decision.acceptance-threshold:0.9}") double acceptanceThreshold,
            @Value("${faq.decision.rejection-threshold:0.1}") double rejectionThreshold,
            @Value("${faq.decision.minimum-similarity:-1.0}") double minimumSimilarity
    ) {
        if (!(0 <= rejectionThreshold && rejectionThreshold < acceptanceThreshold && acceptanceThreshold <= 1)) {
            throw new IllegalArgumentException("FAQ 판정 기준은 0 ≤ 거절 기준 < 채택 기준 ≤ 1이어야 합니다.");
        }
        if (!Double.isFinite(minimumSimilarity) || minimumSimilarity < -1.0 || minimumSimilarity > 1.0) {
            throw new IllegalArgumentException("faq.decision.minimum-similarity는 -1~1이어야 합니다.");
        }

        this.client = client;
        this.acceptanceThreshold = acceptanceThreshold;
        this.rejectionThreshold = rejectionThreshold;
        this.minimumSimilarity = minimumSimilarity;
    }

    public FaqAnswerDecision evaluate(String question, List<FaqMatch> candidates, String conversationContext) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("판정할 질문이 비어 있습니다.");
        }
        if (candidates.isEmpty()) {
            return new FaqAnswerDecision(FaqAnswerDecisionStatus.REJECTED, null, null, null, 0, null, null, 0);
        }
        // 후보는 유사도 내림차순이라 첫 후보가 1위다. 1위가 기준보다 낮으면 판정 모델을 부르지 않는다(같은 값은 판정한다).
        if (candidates.getFirst().getSimilarity() < minimumSimilarity) {
            return new FaqAnswerDecision(FaqAnswerDecisionStatus.SKIPPED, null, null, null, 0, 0L, null, 0);
        }

        long startedAt = System.nanoTime();
        Long totalTokens = 0L;
        Double bestScore = null;
        int calls = 0;
        FaqAnswerDecisionStatus status = FaqAnswerDecisionStatus.REJECTED;

        for (FaqMatch candidate : candidates) {
            calls++;
            Optional<FaqAnswerScores> response = client.score(question, candidate, conversationContext);
            if (response.isEmpty()) {
                return result(FaqAnswerDecisionStatus.UNDETERMINED, null, null, startedAt, null, bestScore, calls);
            }

            FaqAnswerScores scores = response.get();
            Long candidateTokens = scores.totalTokens();
            totalTokens = totalTokens != null && candidateTokens != null ? totalTokens + candidateTokens : null;

            double lowestScore = Math.min(scores.sameTarget(), scores.requiredInformation());
            bestScore = bestScore == null ? lowestScore : Math.max(bestScore, lowestScore);
            if (lowestScore >= acceptanceThreshold) {
                return result(
                        FaqAnswerDecisionStatus.ACCEPTED, candidate, scores, startedAt, totalTokens, bestScore, calls);
            }
            if (lowestScore > rejectionThreshold) {
                status = FaqAnswerDecisionStatus.UNDETERMINED;
            }
        }

        return result(status, null, null, startedAt, totalTokens, bestScore, calls);
    }

    private FaqAnswerDecision result(
            FaqAnswerDecisionStatus status,
            FaqMatch faq,
            FaqAnswerScores selectedScores,
            long startedAt,
            Long totalTokens,
            Double score,
            int calls
    ) {
        long latencyMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
        return new FaqAnswerDecision(
                status, faq, selectedScores, client.model(), latencyMillis, totalTokens, score, calls);
    }
}
