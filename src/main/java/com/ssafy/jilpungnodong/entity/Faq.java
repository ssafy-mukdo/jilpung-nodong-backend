package com.ssafy.jilpungnodong.entity;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 적재(upsert)에 쓰는 값만 담는다. active, reviewed_at, review_basis, source_url 은 사람이 관리하는 값이라 여기에 없다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class Faq {

    private Long faqId;

    private String sourceKey;

    private String category;

    private String title;

    private String question;

    private String answer;

    /** JSON 문자열. SQL 에서 CAST(... AS jsonb) 로 바꾼다. */
    private String sourceMetadata;

    private String embeddingModel;

    private String embeddingInputHash;

    private String embeddingInput;

    private float[] embedding;

    /** 임베딩까지 새로 만들어 upsert 할 때 쓴다. */
    public static Faq create(
            String sourceKey,
            String category,
            String title,
            String question,
            String answer,
            String sourceMetadata,
            String embeddingModel,
            String embeddingInputHash,
            String embeddingInput,
            float[] embedding
    ) {
        return Faq.builder()
                .sourceKey(sourceKey)
                .category(category)
                .title(title)
                .question(question)
                .answer(answer)
                .sourceMetadata(sourceMetadata)
                .embeddingModel(embeddingModel)
                .embeddingInputHash(embeddingInputHash)
                .embeddingInput(embeddingInput)
                .embedding(embedding)
                .build();
    }

    /** 임베딩은 그대로 두고 본문만 갱신할 때 쓴다. 임베딩 관련 필드는 비어 있다. */
    public static Faq createForBodyUpdate(
            String sourceKey,
            String category,
            String title,
            String question,
            String answer,
            String sourceMetadata
    ) {
        return Faq.builder()
                .sourceKey(sourceKey)
                .category(category)
                .title(title)
                .question(question)
                .answer(answer)
                .sourceMetadata(sourceMetadata)
                .build();
    }
}
