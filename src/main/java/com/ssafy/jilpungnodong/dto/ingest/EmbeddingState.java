package com.ssafy.jilpungnodong.dto.ingest;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * DB 에 이미 들어 있는 행의 임베딩 상태. 같은 입력이면 임베딩 API 호출을 건너뛰기 위해 조회한다.
 * MyBatis 가 필드에 직접 값을 채운다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EmbeddingState {

    private String sourceKey;

    private String embeddingInputHash;

    private String embeddingModel;

    /** embedding 컬럼이 NULL 이 아니면 true */
    private boolean embeddingPresent;

    /**
     * 사람이 검수를 끝낸 행이면 true (FAQ 의 reviewed_at 이 NULL 이 아닐 때).
     * 검수가 끝난 행은 재적재가 건드리지 않는다. 상담 사례에는 검수 개념이 없어 항상 false.
     */
    private boolean reviewed;
}
