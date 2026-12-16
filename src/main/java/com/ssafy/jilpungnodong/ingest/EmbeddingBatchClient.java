package com.ssafy.jilpungnodong.ingest;

import java.util.ArrayList;
import java.util.List;

import org.springframework.ai.embedding.Embedding;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.embedding.EmbeddingResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 여러 텍스트를 한 번의 API 호출로 임베딩하고, 응답이 요청과 맞는지 검사한다.
 *
 * 재시도는 여기서 하지 않는다. OpenAI SDK 가 429/5xx/네트워크 오류를 이미 재시도하므로(spring.ai.openai.max-retries)
 * 여기서 또 재시도하면 횟수가 곱해져 한도 초과가 더 심해진다.
 * SDK 재시도를 다 쓰고도 429 로 실패한 경우에만, 긴 대기(ingest.rate-limit-cooldown) 후 다시 시도하는 일을
 * IngestService 가 맡는다.
 */
@Component
@ConditionalOnProperty(prefix = "ingest", name = "enabled", havingValue = "true")
public class EmbeddingBatchClient {

    private final EmbeddingModel embeddingModel;
    private final int dimension;
    private final String modelName;

    public EmbeddingBatchClient(
            EmbeddingModel embeddingModel,
            IngestProperties properties,
            @Value("${spring.ai.openai.embedding.model}") String modelName
    ) {
        this.embeddingModel = embeddingModel;
        this.dimension = properties.embeddingDimension();
        this.modelName = modelName;
    }

    /** DB 의 embedding_model 컬럼에 저장하는 값 */
    public String modelName() {
        return modelName;
    }

    /** 입력과 같은 순서로 벡터를 돌려준다. 응답 개수나 차원이 맞지 않으면 예외를 던진다. */
    public List<float[]> embed(List<String> texts) {
        EmbeddingResponse response = embeddingModel.embedForResponse(texts);
        return validate(response.getResults(), texts.size(), dimension);
    }

    static List<float[]> validate(List<Embedding> results, int expectedCount, int expectedDimension) {
        if (results == null || results.size() != expectedCount) {
            throw new IngestException("임베딩 응답 개수가 요청과 다릅니다. 요청=" + expectedCount
                    + ", 응답=" + (results == null ? 0 : results.size()));
        }
        // 응답의 index 로 요청 순서를 맞춘다. 순서가 바뀌어 와도 다른 행의 벡터가 들어가지 않게 하기 위함이다.
        float[][] ordered = new float[expectedCount][];
        for (Embedding embedding : results) {
            Integer index = embedding.getIndex();
            if (index == null || index < 0 || index >= expectedCount || ordered[index] != null) {
                throw new IngestException("임베딩 응답의 index 가 올바르지 않습니다. index=" + index);
            }
            float[] vector = embedding.getOutput();
            if (vector == null || vector.length != expectedDimension) {
                throw new IngestException("임베딩 차원이 다릅니다. 기대=" + expectedDimension
                        + ", 실제=" + (vector == null ? 0 : vector.length));
            }
            ordered[index] = vector;
        }
        List<float[]> vectors = new ArrayList<>(expectedCount);
        for (float[] vector : ordered) {
            vectors.add(vector);
        }
        return vectors;
    }
}
