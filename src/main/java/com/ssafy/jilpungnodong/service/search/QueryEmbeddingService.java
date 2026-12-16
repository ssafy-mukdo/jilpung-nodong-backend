package com.ssafy.jilpungnodong.service.search;

import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.stereotype.Service;

/**
 * 검색 질문 한 줄을 임베딩 벡터로 바꾼다. 모델은 spring.ai.openai.embedding.model 설정을 따른다.
 * 재시도는 SDK 계층(spring.ai.openai.max-retries)에서 하므로 여기서 다시 하지 않는다.
 */
@Service
public class QueryEmbeddingService {

    private final EmbeddingModel embeddingModel;

    public QueryEmbeddingService(EmbeddingModel embeddingModel) {
        this.embeddingModel = embeddingModel;
    }

    /** 빈 질문은 임베딩 API 를 부르기 전에 거절한다. */
    public float[] embed(String question) {
        if (question == null || question.isBlank()) {
            throw new IllegalArgumentException("검색할 질문이 비어 있습니다.");
        }
        float[] vector = embeddingModel.embed(question.strip());
        if (vector == null || vector.length == 0) {
            throw new IllegalStateException("질문 임베딩 결과가 비어 있습니다.");
        }
        return vector;
    }
}
