package com.ssafy.jilpungnodong.ingest;

import java.util.EnumMap;
import java.util.Map;

/** CSV 파일 하나를 처리하는 동안의 집계. 로그에 찍어 사용자가 기대 값과 비교한다. */
final class IngestStats {

    int rowsRead;
    /** 필수 값이 비었거나 id 가 중복되어 건너뛴 행 */
    int invalid;
    int batches;
    int embeddingCalls;
    /** 새로 임베딩해서 upsert 가 반영된 행 */
    int embedded;
    /** 같은 입력이라 임베딩 호출을 건너뛰고, 본문이 실제로 바뀌어 UPDATE 된 행 */
    int skipped;
    /** 같은 입력이라 임베딩을 건너뛰었고 DB 의 내용도 이미 같아서 UPDATE 가 0건이었던 행(skipped 와 겹치지 않는다) */
    int unchanged;
    /** 이미 검수되어(reviewed_at) 재적재가 건드리지 않은 FAQ 행. 임베딩 호출도 하지 않는다. */
    int protectedReviewed;
    /** 실패한 배치에 들어 있던 행 */
    int failed;
    int maxInputChars;
    final Map<EmbeddingInput.Mode, Integer> modeCounts = new EnumMap<>(EmbeddingInput.Mode.class);

    void countValid(EmbeddingInput input) {
        modeCounts.merge(input.mode(), 1, Integer::sum);
        maxInputChars = Math.max(maxInputChars, input.text().length());
    }

    int valid() {
        return modeCounts.values().stream().mapToInt(Integer::intValue).sum();
    }

    int modeCount(EmbeddingInput.Mode mode) {
        return modeCounts.getOrDefault(mode, 0);
    }
}
