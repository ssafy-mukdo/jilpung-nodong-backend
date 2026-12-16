package com.ssafy.jilpungnodong.ingest;

import java.nio.file.Path;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * CSV 임베딩 적재 설정. 실행 인자로 덮어쓴다(예: --ingest.enabled=true --ingest.limit=20).
 * 테스트용 application.yaml 에는 이 설정이 없으므로 기본값은 @DefaultValue 로도 둔다.
 */
@ConfigurationProperties(prefix = "ingest")
public record IngestProperties(
        @DefaultValue("false") boolean enabled,
        /** FAQ CSV 경로. 비어 있으면 FAQ는 적재하지 않는다. */
        Path faqFile,
        /** 상담 사례 CSV 경로. 비어 있으면 상담 사례는 적재하지 않는다. */
        Path caseFile,
        /** 파일마다 앞에서부터 이 개수의 행만 처리한다. 비어 있으면 전체. */
        Integer limit,
        /** true 이면 CSV 파싱과 분류 집계만 하고 임베딩 API 호출과 DB 쓰기는 하지 않는다. */
        @DefaultValue("false") boolean dryRun,
        @DefaultValue("20") int batchSize,
        /** 임베딩 API 호출 사이의 대기 시간(요청 한도 초과를 줄이기 위함) */
        @DefaultValue("500ms") Duration batchDelay,
        /**
         * SDK 재시도를 모두 쓰고도 429(요청 한도 초과)로 실패한 배치를 다시 시도하기 전에 기다리는 시간.
         * 분당 한도는 잠깐 쉬어야 풀리므로 SDK 의 짧은 백오프(최대 8초)보다 길게 잡는다.
         */
        @DefaultValue("60s") Duration rateLimitCooldown,
        /** 429 로 실패한 배치를 cooldown 후 다시 시도하는 최대 횟수. 0 이면 다시 시도하지 않고 바로 중단한다. */
        @DefaultValue("2") int rateLimitRetries,
        /** DB 컬럼 vector(N) 과 같아야 한다. */
        @DefaultValue("1536") int embeddingDimension,
        // 임시: 출처 이름이 확정되기 전까지 쓰는 값. 한 번 적재한 뒤 바꾸면 같은 데이터가 중복 적재된다.
        @DefaultValue("moel-labor-portal-ruling") String caseSourceName,
        /** 값이 있으면 이 질문을 임베딩해 faq/consultation_case 의 상위 결과를 로그로 보여 준다. */
        String searchQuery,
        @DefaultValue("5") int searchTopK
) {

    public IngestProperties {
        if (limit != null && limit < 1) {
            throw new IllegalArgumentException("ingest.limit은 1 이상이어야 합니다.");
        }
        // 배치가 크면 한 번의 요청이 커지고, 실패했을 때 다시 해야 하는 범위도 커진다.
        if (batchSize < 1 || batchSize > 100) {
            throw new IllegalArgumentException("ingest.batch-size는 1 이상 100 이하여야 합니다.");
        }
        if (batchDelay == null || batchDelay.isNegative()) {
            throw new IllegalArgumentException("ingest.batch-delay는 0 이상이어야 합니다.");
        }
        if (rateLimitCooldown == null || rateLimitCooldown.isNegative()) {
            throw new IllegalArgumentException("ingest.rate-limit-cooldown은 0 이상이어야 합니다.");
        }
        if (rateLimitRetries < 0) {
            throw new IllegalArgumentException("ingest.rate-limit-retries는 0 이상이어야 합니다.");
        }
        if (embeddingDimension < 1) {
            throw new IllegalArgumentException("ingest.embedding-dimension은 1 이상이어야 합니다.");
        }
        if (caseSourceName == null || caseSourceName.isBlank()) {
            throw new IllegalArgumentException("ingest.case-source-name은 비어 있을 수 없습니다.");
        }
        // HNSW 인덱스의 ef_search 기본값이 40 이라 검색 한 번에 후보를 최대 40개까지만 모은다.
        // 그보다 크게 요청해도 40건을 넘겨 돌려받을 수 없으므로 시작할 때 거부한다.
        if (searchTopK < 1 || searchTopK > 40) {
            throw new IllegalArgumentException("ingest.search-top-k는 1 이상 40 이하여야 합니다.");
        }
    }
}
