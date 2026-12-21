package com.ssafy.jilpungnodong.support;

import java.util.List;

import org.springframework.ai.chat.metadata.DefaultUsage;
import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.ai.embedding.EmbeddingResponseMetadata;

/**
 * 임베딩 호출 응답을 흉내 내는 테스트 전용 도우미.
 */
public final class EmbeddingFixtures {

    private EmbeddingFixtures() {
    }

    /** totalTokens 가 null 이면 사용량을 보고하지 않은 응답(기본 EmptyUsage)이다. */
    public static EmbeddingResponse response(float[] vector, Integer totalTokens) {
        Embedding embedding = new Embedding(vector, 0);
        if (totalTokens == null) {
            return new EmbeddingResponse(List.of(embedding));
        }

        return new EmbeddingResponse(
                List.of(embedding),
                new EmbeddingResponseMetadata("test-embedding", new DefaultUsage(totalTokens, 0, totalTokens)));
    }
}
