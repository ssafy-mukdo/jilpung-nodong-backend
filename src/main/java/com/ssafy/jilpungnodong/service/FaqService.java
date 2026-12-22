package com.ssafy.jilpungnodong.service;

import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.dto.search.FaqSearchResult;
import com.ssafy.jilpungnodong.mapper.FaqMapper;

import java.util.List;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class FaqService {

    private static final int VECTOR_DIMENSION = 1536;
    private static final int MAX_TOP_K = 40;

    private final EmbeddingModel embeddingModel;
    private final FaqMapper faqMapper;
    private final int topK;
    private final double minimumSimilarity;

    public FaqService(
            EmbeddingModel embeddingModel,
            FaqMapper faqMapper,
            @Value("${faq.search.top-k:3}") int topK,
            @Value("${faq.search.minimum-similarity:-1.0}") double minimumSimilarity
    ) {
        if (topK < 1 || topK > MAX_TOP_K) {
            throw new IllegalArgumentException("faq.search.top-k는 1~40이어야 합니다.");
        }
        if (!Double.isFinite(minimumSimilarity) || minimumSimilarity < -1.0 || minimumSimilarity > 1.0) {
            throw new IllegalArgumentException("faq.search.minimum-similarity는 -1~1이어야 합니다.");
        }

        this.embeddingModel = embeddingModel;
        this.faqMapper = faqMapper;
        this.topK = topK;
        this.minimumSimilarity = minimumSimilarity;
    }

    public FaqSearchResult search(String question) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("검색할 질문이 비어 있습니다.");
        }

        EmbeddingResponse response = embeddingModel.embedForResponse(List.of(question.strip()));
        float[] vector = response.getResults().isEmpty() ? null : response.getResults().getFirst().getOutput();
        validateVector(vector);

        List<FaqMatch> matches = faqMapper.search(vector, topK, true).stream()
                .filter(match -> match.getSimilarity() >= minimumSimilarity)
                .toList();
        return new FaqSearchResult(matches, embeddingTokens(response));
    }

    private Long embeddingTokens(EmbeddingResponse response) {
        Integer totalTokens = response.getMetadata().getUsage().getTotalTokens();
        return totalTokens == null || totalTokens <= 0 ? null : totalTokens.longValue();
    }

    private void validateVector(float[] vector) {
        if (vector == null || vector.length != VECTOR_DIMENSION) {
            throw new IllegalStateException("FAQ 검색에 필요한 임베딩 차원과 일치하지 않습니다.");
        }

        boolean nonzero = false;
        for (float value : vector) {
            if (!Float.isFinite(value)) {
                throw new IllegalStateException("질문 임베딩에 유효하지 않은 값이 포함되어 있습니다.");
            }
            nonzero |= value != 0;
        }
        if (!nonzero) {
            throw new IllegalStateException("질문 임베딩이 영벡터입니다.");
        }
    }
}
