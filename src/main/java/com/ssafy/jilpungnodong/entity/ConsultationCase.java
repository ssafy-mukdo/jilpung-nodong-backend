package com.ssafy.jilpungnodong.entity;

import java.time.LocalDate;

import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * 적재(upsert)에 쓰는 값만 담는다. active, excluded_reason 은 사람이 관리하는 값이라 여기에 없다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@Builder(access = AccessLevel.PRIVATE)
public class ConsultationCase {

    private Long caseId;

    private String sourceName;

    private String sourceKey;

    private String title;

    /** 원본이 #NAME 같은 오류 값이면 null */
    private String question;

    private String answer;

    private LocalDate answeredAt;

    private String docNo;

    /** JSON 문자열. SQL 에서 CAST(... AS jsonb) 로 바꾼다. */
    private String sourceMetadata;

    private String embeddingModel;

    private String embeddingInputHash;

    private String embeddingInput;

    private float[] embedding;

    /** 임베딩까지 새로 만들어 upsert 할 때 쓴다. */
    public static ConsultationCase create(
            String sourceName,
            String sourceKey,
            String title,
            String question,
            String answer,
            LocalDate answeredAt,
            String docNo,
            String sourceMetadata,
            String embeddingModel,
            String embeddingInputHash,
            String embeddingInput,
            float[] embedding
    ) {
        return ConsultationCase.builder()
                .sourceName(sourceName)
                .sourceKey(sourceKey)
                .title(title)
                .question(question)
                .answer(answer)
                .answeredAt(answeredAt)
                .docNo(docNo)
                .sourceMetadata(sourceMetadata)
                .embeddingModel(embeddingModel)
                .embeddingInputHash(embeddingInputHash)
                .embeddingInput(embeddingInput)
                .embedding(embedding)
                .build();
    }

    /** 임베딩은 그대로 두고 본문만 갱신할 때 쓴다. 임베딩 관련 필드는 비어 있다. */
    public static ConsultationCase createForBodyUpdate(
            String sourceName,
            String sourceKey,
            String title,
            String question,
            String answer,
            LocalDate answeredAt,
            String docNo,
            String sourceMetadata
    ) {
        return ConsultationCase.builder()
                .sourceName(sourceName)
                .sourceKey(sourceKey)
                .title(title)
                .question(question)
                .answer(answer)
                .answeredAt(answeredAt)
                .docNo(docNo)
                .sourceMetadata(sourceMetadata)
                .build();
    }
}
