package com.ssafy.jilpungnodong.ingest;

import com.openai.errors.OpenAIServiceException;
import com.ssafy.jilpungnodong.dto.ingest.EmbeddingState;
import com.ssafy.jilpungnodong.dto.search.CaseMatch;
import com.ssafy.jilpungnodong.dto.search.FaqMatch;
import com.ssafy.jilpungnodong.entity.ConsultationCase;
import com.ssafy.jilpungnodong.entity.Faq;
import com.ssafy.jilpungnodong.mapper.ConsultationCaseMapper;
import com.ssafy.jilpungnodong.mapper.FaqMapper;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.extern.slf4j.Slf4j;
import org.apache.commons.csv.CSVRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * CSV 를 읽어 임베딩을 만들고 DB 에 적재한다. 여러 번 실행해도 안전하다(source_key 기준 upsert).
 *
 * 배치(batch-size 행)마다 다음 순서로 처리한다.
 *   1) 이미 사람이 검수한 FAQ 행(reviewed_at 있음)은 건드리지 않고 건너뛴다(임베딩 호출도 하지 않는다)
 *   2) DB 에 같은 source_key 의 행이 있고 임베딩 입력 해시와 모델이 같으면 임베딩 API 를 건너뛰고 본문만 갱신
 *   3) 나머지만 모아서 임베딩 API 를 한 번 호출 (429 로 실패하면 쉬었다가 같은 배치를 다시 시도)
 *   4) 배치 하나를 트랜잭션 하나로 DB 에 반영
 * 배치가 실패하면 거기서 멈춘다. 앞선 배치는 이미 반영되어 있으므로 같은 명령을 다시 실행하면 이어서 진행된다.
 */
@Slf4j
@Service
@ConditionalOnProperty(prefix = "ingest", name = "enabled", havingValue = "true")
public class IngestService {

    private static final int LOG_TITLE_MAX_CHARS = 50;
    private static final int HTTP_TOO_MANY_REQUESTS = 429;
    /** 원인 사슬을 따라가는 최대 깊이. 순환 참조로 무한 반복하는 것을 막는다. */
    private static final int MAX_CAUSE_DEPTH = 8;

    private final IngestProperties properties;
    private final EmbeddingBatchClient embeddingClient;
    private final FaqMapper faqMapper;
    private final ConsultationCaseMapper caseMapper;
    private final TransactionTemplate transactionTemplate;
    private final Sleeper sleeper;

    @Autowired
    public IngestService(
            IngestProperties properties,
            EmbeddingBatchClient embeddingClient,
            FaqMapper faqMapper,
            ConsultationCaseMapper caseMapper,
            PlatformTransactionManager transactionManager
    ) {
        this(properties, embeddingClient, faqMapper, caseMapper, transactionManager, Thread::sleep);
    }

    IngestService(
            IngestProperties properties,
            EmbeddingBatchClient embeddingClient,
            FaqMapper faqMapper,
            ConsultationCaseMapper caseMapper,
            PlatformTransactionManager transactionManager,
            Sleeper sleeper
    ) {
        this.properties = properties;
        this.embeddingClient = embeddingClient;
        this.faqMapper = faqMapper;
        this.caseMapper = caseMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
        this.sleeper = sleeper;
    }

    @FunctionalInterface
    interface Sleeper {

        void sleep(Duration duration) throws InterruptedException;
    }

    public void run() {
        run(new HashMap<>());
    }

    /**
     * @param statsSink 파일별 집계("faq", "case")를 담아 돌려받을 곳. 중간에 실패해도 그때까지의 집계가 남는다.
     *                  로그로만 나가던 집계를 테스트에서 확인하기 위한 관찰 지점이다.
     */
    void run(Map<String, IngestStats> statsSink) {
        String searchQuery = properties.searchQuery();
        // null 은 "지정 안 함". 값이 있는데 공백뿐이면(전각 공백, NBSP 포함) 실수이므로 임베딩을 부르기 전에 거부한다.
        boolean hasSearchQuery = searchQuery != null;
        if (hasSearchQuery && EmbeddingInput.normalize(searchQuery).isEmpty()) {
            throw new IngestFailedException("ingest.search-query 가 비어 있거나 공백뿐입니다. 검색할 질문을 적거나 이 값을 빼 주세요.");
        }
        if (properties.faqFile() == null && properties.caseFile() == null && !hasSearchQuery) {
            log.warn("처리할 작업이 없습니다. --ingest.faq-file, --ingest.case-file, --ingest.search-query 중 하나를 지정하세요.");
            return;
        }
        if (properties.dryRun()) {
            log.info("dry-run: CSV 파싱과 집계만 합니다. 임베딩 API 와 DB 는 사용하지 않습니다.");
        }
        if (properties.faqFile() != null) {
            ingestFile(
                    "faq",
                    properties.faqFile(),
                    IngestRow.FAQ_COLUMNS,
                    IngestRow::fromFaq,
                    new FaqTarget(),
                    statsSink
            );
        }
        if (properties.caseFile() != null) {
            ingestFile(
                    "case",
                    properties.caseFile(),
                    IngestRow.CASE_COLUMNS,
                    IngestRow::fromCase,
                    new CaseTarget(),
                    statsSink
            );
        }
        if (hasSearchQuery) {
            search(searchQuery);
        }
    }

    private void ingestFile(
            String label,
            Path file,
            List<String> columns,
            Function<CSVRecord, IngestRow> parser,
            Target target,
            Map<String, IngestStats> statsSink
    ) {
        String fileName = file.getFileName().toString();
        long maxRecords = properties.limit() == null ? Long.MAX_VALUE : properties.limit();
        IngestStats stats = new IngestStats();
        statsSink.put(label, stats);
        Set<String> seenKeys = new HashSet<>();
        List<IngestRow> batch = new ArrayList<>(properties.batchSize());
        log.info(
                "[{}] 시작 file={} limit={} batchSize={} dryRun={}",
                label,
                fileName,
                properties.limit(),
                properties.batchSize(),
                properties.dryRun()
        );

        try {
            CsvFileReader.forEachRecord(file, columns, maxRecords, record -> {
                stats.rowsRead++;
                IngestRow row;
                try {
                    row = parser.apply(record);
                } catch (IllegalArgumentException e) {
                    stats.invalid++;
                    log.warn("[{}] 행을 건너뜁니다. record={} 사유={}", label, record.getRecordNumber(), e.getMessage());
                    return;
                }
                if (!seenKeys.add(row.sourceKey())) {
                    stats.invalid++;
                    log.warn("[{}] 행을 건너뜁니다. record={} 사유=id 중복", label, record.getRecordNumber());
                    return;
                }
                stats.countValid(row.embeddingInput());
                batch.add(row);
                if (batch.size() >= properties.batchSize()) {
                    flush(label, fileName, batch, stats, target);
                    batch.clear();
                }
            });
            flush(label, fileName, batch, stats, target);
        } finally {
            // 중간에 실패해도 어디까지 처리했는지 남긴다.
            // 처리한 행은 embedded(새로 임베딩) + skipped(임베딩 재사용, 본문 갱신) + unchanged(재사용, 이미 같은 내용)
            // + protectedReviewed(검수된 행) + failed(실패한 배치) 로 나뉜다.
            log.info(
                    "[{}] 요약 file={} rows={} valid={} invalid={} question_only={} title_question={} title_only={} "
                            + "maxInputChars={} batches={} embeddingCalls={} embedded={} skipped={} unchanged={} "
                            + "protectedReviewed={} failed={}{}",
                    label,
                    fileName,
                    stats.rowsRead,
                    stats.valid(),
                    stats.invalid,
                    stats.modeCount(EmbeddingInput.Mode.QUESTION_ONLY),
                    stats.modeCount(EmbeddingInput.Mode.TITLE_QUESTION),
                    stats.modeCount(EmbeddingInput.Mode.TITLE_ONLY),
                    stats.maxInputChars,
                    stats.batches,
                    stats.embeddingCalls,
                    stats.embedded,
                    stats.skipped,
                    stats.unchanged,
                    stats.protectedReviewed,
                    stats.failed,
                    properties.dryRun() ? " (dry-run: API/DB 미사용)" : ""
            );
        }
    }

    private void flush(String label, String fileName, List<IngestRow> batch, IngestStats stats, Target target) {
        if (batch.isEmpty() || properties.dryRun()) {
            return;
        }
        int batchNo = ++stats.batches;
        String firstKey = batch.get(0).sourceKey();
        String lastKey = batch.get(batch.size() - 1).sourceKey();

        BatchOutcome outcome;
        try {
            outcome = processBatch(label, fileName, batchNo, batch, stats, target);
        } catch (WaitInterruptedException e) {
            // 사용자가 중단한 것이지 배치가 잘못된 것이 아니므로 failed 로 세지 않는다. 이 배치는 DB 에 반영되지 않았다.
            log.warn(
                    "[{}] 배치 {} 를 처리하다 중단되었습니다 (source_key {} ~ {}). 이 배치는 DB 에 반영되지 않았습니다. "
                            + "앞선 배치는 반영되어 있고, 같은 명령을 다시 실행하면 이어서 진행합니다.",
                    label,
                    batchNo,
                    firstKey,
                    lastKey
            );
            throw new IngestFailedException("배치 " + batchNo + " 처리 중 중단되어 적재를 멈춥니다.", e);
        } catch (RuntimeException e) {
            stats.failed += batch.size();
            log.error(
                    "[{}] 배치 {} 실패 (source_key {} ~ {}, {}행). 원인: {}. 앞선 배치는 DB 에 반영되어 있고, "
                            + "같은 명령을 다시 실행하면 이어서 진행합니다.",
                    label,
                    batchNo,
                    firstKey,
                    lastKey,
                    batch.size(),
                    describe(e)
            );
            throw new IngestFailedException("배치 " + batchNo + " 실패로 적재를 중단합니다.", e);
        }

        // 여기까지 왔다면 트랜잭션이 커밋된 것이다. 롤백된 배치가 집계에 섞이지 않도록 이제서야 더한다.
        stats.embedded += outcome.embedded;
        stats.skipped += outcome.skipped;
        stats.unchanged += outcome.unchanged;
        stats.protectedReviewed += outcome.protectedReviewed;
        log.info(
                "[{}] 배치 {} 반영 rows={} embedded={} skipped={} unchanged={} protectedReviewed={}",
                label,
                batchNo,
                batch.size(),
                outcome.embedded,
                outcome.skipped,
                outcome.unchanged,
                outcome.protectedReviewed
        );

        // 대기는 반영이 끝난 뒤에 한다. 대기 중 중단되어도 이미 반영된 배치를 실패로 세지 않기 위해 try 밖에 둔다.
        if (outcome.embeddingCalled) {
            try {
                pause(properties.batchDelay());
            } catch (WaitInterruptedException e) {
                log.warn("[{}] 배치 {} 는 반영되었고, 다음 배치를 기다리다 중단되었습니다. 같은 명령을 다시 실행하면 이어서 진행합니다.", label, batchNo);
                throw new IngestFailedException("배치 " + batchNo + " 반영 후 대기 중 중단되어 적재를 멈춥니다.", e);
            }
        }
    }

    /** 배치 하나를 처리하고, 커밋까지 끝난 뒤의 행 수 집계를 돌려준다. 실패하면 예외를 던진다(집계는 돌려주지 않는다). */
    private BatchOutcome processBatch(
            String label,
            String fileName,
            int batchNo,
            List<IngestRow> batch,
            IngestStats stats,
            Target target
    ) {
        String model = embeddingClient.modelName();
        Map<String, EmbeddingState> states = target.findStates(
                        batch.stream().map(IngestRow::sourceKey).toList())
                .stream()
                .collect(Collectors.toMap(EmbeddingState::getSourceKey, Function.identity()));

        List<IngestRow> reuse = new ArrayList<>();
        List<IngestRow> toEmbed = new ArrayList<>();
        int protectedRows = 0;
        for (IngestRow row : batch) {
            EmbeddingState state = states.get(row.sourceKey());
            if (state != null && state.isReviewed()) {
                // 검수된 행은 임베딩 호출 전에 걸러 낸다. 로그에는 source_key 만 남긴다(본문은 남기지 않는다).
                log.warn("[{}] 검수된 행이라 갱신하지 않습니다. source_key={}", label, row.sourceKey());
                protectedRows++;
                continue;
            }
            boolean sameInput = state != null
                    && state.isEmbeddingPresent()
                    && model.equals(state.getEmbeddingModel())
                    && row.embeddingInput().sha256().equals(state.getEmbeddingInputHash());
            (sameInput ? reuse : toEmbed).add(row);
        }

        List<float[]> vectors = List.of();
        if (!toEmbed.isEmpty()) {
            vectors = embedWithCooldown(
                    label,
                    batchNo,
                    toEmbed.stream().map(row -> row.embeddingInput().text()).toList(),
                    stats
            );
        }
        if (reuse.isEmpty() && toEmbed.isEmpty()) {
            return new BatchOutcome(false, protectedRows);
        }

        List<float[]> embedded = vectors;
        boolean embeddingCalled = !toEmbed.isEmpty();
        final int alreadyProtected = protectedRows;
        // 결과 객체는 트랜잭션 안에서 만들어 커밋이 끝난 뒤에만 돌려받는다.
        return transactionTemplate.execute(status -> {
            BatchOutcome outcome = new BatchOutcome(embeddingCalled, alreadyProtected);
            for (IngestRow row : reuse) {
                // 0건이면 DB 의 내용이 이미 같아서 바꿀 게 없었던 것이다.
                if (target.updateBody(row, fileName) > 0) {
                    outcome.skipped++;
                } else {
                    outcome.unchanged++;
                }
            }
            for (int i = 0; i < toEmbed.size(); i++) {
                IngestRow row = toEmbed.get(i);
                if (target.upsert(row, fileName, model, embedded.get(i)) > 0) {
                    outcome.embedded++;
                } else {
                    // upsert 가 0건인 경우는 조회 뒤 적재 사이에 사람이 검수를 끝내 SQL 의 보호 조건에 걸린 때뿐이다.
                    log.warn("[{}] 검수된 행이라 갱신하지 않았습니다. source_key={}", label, row.sourceKey());
                    outcome.protectedReviewed++;
                }
            }
            return outcome;
        });
    }

    /**
     * 임베딩 API 를 부른다. SDK 가 재시도를 다 쓰고도 429(요청 한도 초과)로 실패하면, 한도가 풀리도록
     * ingest.rate-limit-cooldown 만큼 쉰 뒤 같은 요청을 ingest.rate-limit-retries 번까지 다시 보낸다.
     * 429 가 아닌 실패는 쉬지 않고 바로 던진다. 이 단계는 DB 에 아무것도 쓰기 전이라 다시 보내도 안전하다.
     */
    private List<float[]> embedWithCooldown(String label, int batchNo, List<String> texts, IngestStats stats) {
        int cooldownRetries = 0;
        while (true) {
            try {
                // 실패한 시도도 실제로 보낸 요청이므로 시도마다 센다.
                stats.embeddingCalls++;
                return embeddingClient.embed(texts);
            } catch (RuntimeException e) {
                if (!isRateLimited(e) || cooldownRetries >= properties.rateLimitRetries()) {
                    throw e;
                }
                cooldownRetries++;
                log.warn(
                        "[{}] 배치 {} 요청 한도 초과(429). {} 쉬고 다시 시도합니다 ({}/{}).",
                        label,
                        batchNo,
                        properties.rateLimitCooldown(),
                        cooldownRetries,
                        properties.rateLimitRetries()
                );
                pause(properties.rateLimitCooldown());
            }
        }
    }

    /**
     * SDK 는 429 를 com.openai.errors.RateLimitException(OpenAIServiceException 의 하위 클래스, statusCode() == 429)으로
     * 던진다. 다른 예외로 감싸졌을 수 있어 원인 사슬을 따라가며 상태 코드로 판단한다.
     */
    static boolean isRateLimited(Throwable error) {
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (current instanceof OpenAIServiceException service && service.statusCode() == HTTP_TOO_MANY_REQUESTS) {
                return true;
            }
            current = current.getCause();
        }
        return false;
    }

    private void pause(Duration duration) {
        if (duration.isZero() || duration.isNegative()) {
            return;
        }
        try {
            sleeper.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WaitInterruptedException(e);
        }
    }

    private void search(String rawQuery) {
        if (properties.dryRun()) {
            log.info("[search] dry-run 이라 질문 임베딩과 검색을 건너뜁니다.");
            return;
        }
        String query = EmbeddingInput.normalize(rawQuery);
        int topK = properties.searchTopK();
        log.info("[search] query={} topK={}", truncate(query, 80), topK);
        float[] queryEmbedding = embeddingClient.embed(List.of(query)).get(0);

        // 확인용 검색은 꺼 둔(active=false) 행까지 함께 보여 준다. active 여부는 로그에 같이 찍는다.
        List<FaqMatch> faqs = faqMapper.search(queryEmbedding, topK, false);
        for (int i = 0; i < faqs.size(); i++) {
            FaqMatch hit = faqs.get(i);
            log.info(
                    "[search][faq] #{} faq_id={} source_key={} similarity={} active={} title={}",
                    i + 1,
                    hit.getFaqId(),
                    hit.getSourceKey(),
                    formatSimilarity(hit.getSimilarity()),
                    hit.isActive(),
                    truncate(hit.getTitle(), LOG_TITLE_MAX_CHARS)
            );
        }
        List<CaseMatch> cases = caseMapper.search(queryEmbedding, topK, false);
        for (int i = 0; i < cases.size(); i++) {
            CaseMatch hit = cases.get(i);
            log.info(
                    "[search][case] #{} case_id={} source_key={} similarity={} active={} title={}",
                    i + 1,
                    hit.getCaseId(),
                    hit.getSourceKey(),
                    formatSimilarity(hit.getSimilarity()),
                    hit.isActive(),
                    truncate(hit.getTitle(), LOG_TITLE_MAX_CHARS)
            );
        }
    }

    private static String formatSimilarity(double similarity) {
        return String.format(Locale.ROOT, "%.4f", similarity);
    }

    private static String truncate(String text, int maxChars) {
        if (text == null) {
            return "";
        }
        return text.length() <= maxChars ? text : text.substring(0, maxChars) + "...";
    }

    /**
     * 로그에 남길 예외 설명. 원인 사슬의 예외 이름만 남기고 메시지는 남기지 않는다.
     * SDK/HTTP 예외 메시지에는 응답 본문이 들어갈 수 있고, DB 예외 메시지에는 제약조건을 어긴 행의 전체 내용(본문, 벡터)이
     * 들어갈 수 있기 때문이다. 대신 원인을 가려낼 수 있는 값만 붙인다.
     *   - OpenAI SDK 의 HTTP 오류: HTTP 상태 코드(status)
     *   - SQL 오류: SQLState
     *   - IngestFailedException: 우리가 쓴 고정 문구라서 메시지를 그대로 남긴다
     */
    static String describe(Throwable error) {
        StringBuilder sb = new StringBuilder();
        Throwable current = error;
        for (int depth = 0; current != null && depth < MAX_CAUSE_DEPTH; depth++) {
            if (!sb.isEmpty()) {
                sb.append(" <- ");
            }
            sb.append(current.getClass().getSimpleName());
            if (current instanceof SQLException sql) {
                sb.append("[sqlState=").append(sql.getSQLState()).append(']');
            } else if (current instanceof OpenAIServiceException service) {
                sb.append("[status=").append(service.statusCode()).append(']');
            } else if (current instanceof IngestFailedException && current.getMessage() != null) {
                sb.append(": ").append(truncate(current.getMessage(), 300));
            }
            current = current.getCause();
        }
        return sb.toString();
    }

    /** 대기 중 인터럽트되었음을 알리는 내부 신호. 배치 실패와 구분하기 위해 따로 둔다. */
    private static final class WaitInterruptedException extends RuntimeException {

        WaitInterruptedException(InterruptedException cause) {
            super(cause);
        }
    }

    /** 배치 하나가 커밋된 뒤의 행 수 집계. 전체 집계(IngestStats)에는 커밋이 끝난 뒤에만 더한다. */
    private static final class BatchOutcome {

        /** 임베딩 API 를 불렀는지. 불렀을 때만 다음 배치 전에 쉰다. */
        final boolean embeddingCalled;
        /** 새로 임베딩해 upsert 가 반영된 행 */
        int embedded;
        /** 임베딩은 재사용하고 본문이 실제로 바뀐 행 */
        int skipped;
        /** 임베딩을 재사용했고 DB 의 내용도 이미 같아 UPDATE 가 0건이었던 행 */
        int unchanged;
        /** 검수된 행이라 건드리지 않은 행 */
        int protectedReviewed;

        BatchOutcome(boolean embeddingCalled, int protectedReviewed) {
            this.embeddingCalled = embeddingCalled;
            this.protectedReviewed = protectedReviewed;
        }
    }

    /** FAQ 와 상담 사례가 다른 부분(테이블, 컬럼)만 분리한 저장 동작. upsert/updateBody 는 반영된 행 수를 돌려준다. */
    private interface Target {

        List<EmbeddingState> findStates(List<String> sourceKeys);

        int upsert(IngestRow row, String sourceFile, String model, float[] embedding);

        int updateBody(IngestRow row, String sourceFile);
    }

    private final class FaqTarget implements Target {

        @Override
        public List<EmbeddingState> findStates(List<String> sourceKeys) {
            return faqMapper.findEmbeddingStates(sourceKeys);
        }

        @Override
        public int upsert(IngestRow row, String sourceFile, String model, float[] embedding) {
            return faqMapper.upsert(Faq.create(
                    row.sourceKey(),
                    row.category(),
                    row.title(),
                    row.question(),
                    row.answer(),
                    row.sourceMetadataJson(sourceFile),
                    model,
                    row.embeddingInput().sha256(),
                    row.embeddingInput().text(),
                    embedding
            ));
        }

        @Override
        public int updateBody(IngestRow row, String sourceFile) {
            return faqMapper.updateBody(Faq.createForBodyUpdate(
                    row.sourceKey(),
                    row.category(),
                    row.title(),
                    row.question(),
                    row.answer(),
                    row.sourceMetadataJson(sourceFile)
            ));
        }
    }

    private final class CaseTarget implements Target {

        @Override
        public List<EmbeddingState> findStates(List<String> sourceKeys) {
            return caseMapper.findEmbeddingStates(properties.caseSourceName(), sourceKeys);
        }

        @Override
        public int upsert(IngestRow row, String sourceFile, String model, float[] embedding) {
            return caseMapper.upsert(ConsultationCase.create(
                    properties.caseSourceName(),
                    row.sourceKey(),
                    row.title(),
                    row.question(),
                    row.answer(),
                    row.answeredAt(),
                    row.docNo(),
                    row.sourceMetadataJson(sourceFile),
                    model,
                    row.embeddingInput().sha256(),
                    row.embeddingInput().text(),
                    embedding
            ));
        }

        @Override
        public int updateBody(IngestRow row, String sourceFile) {
            return caseMapper.updateBody(ConsultationCase.createForBodyUpdate(
                    properties.caseSourceName(),
                    row.sourceKey(),
                    row.title(),
                    row.question(),
                    row.answer(),
                    row.answeredAt(),
                    row.docNo(),
                    row.sourceMetadataJson(sourceFile)
            ));
        }
    }
}
