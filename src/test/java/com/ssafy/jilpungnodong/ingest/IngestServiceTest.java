package com.ssafy.jilpungnodong.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.openai.core.http.Headers;
import com.openai.errors.InternalServerException;
import com.openai.errors.OpenAIIoException;
import com.openai.errors.RateLimitException;
import com.openai.models.ErrorObject;
import com.ssafy.jilpungnodong.dto.ingest.EmbeddingState;
import com.ssafy.jilpungnodong.entity.ConsultationCase;
import com.ssafy.jilpungnodong.entity.Faq;
import com.ssafy.jilpungnodong.mapper.ConsultationCaseMapper;
import com.ssafy.jilpungnodong.mapper.FaqMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;

class IngestServiceTest {

    private static final String FAQ_HEADER = "\"id\",\"category\",\"title\",\"question\",\"answer\"\r\n";
    private static final String CASE_HEADER =
            "\"id\",\"title\",\"question\",\"answer\",\"answer_date\",\"doc_no\"\r\n";
    /** 로그에 절대 나오면 안 되는 값을 흉내 낸 표식 */
    private static final String MARKER = "SECRET-MARKER";
    private static final Duration COOLDOWN = Duration.ofSeconds(60);

    @TempDir
    Path dir;

    private final EmbeddingBatchClient embeddingClient = mock(EmbeddingBatchClient.class);
    private final FaqMapper faqMapper = mock(FaqMapper.class);
    private final ConsultationCaseMapper caseMapper = mock(ConsultationCaseMapper.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    /** 실제로 기다리지 않고, 기다리려던 시간만 기록한다. */
    private final List<Duration> sleeps = new ArrayList<>();
    /** run 이 끝나거나 실패한 뒤 파일별 집계를 확인하는 곳 */
    private final Map<String, IngestStats> statsSink = new HashMap<>();

    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void setUp() {
        when(embeddingClient.modelName()).thenReturn("test-model");
        when(embeddingClient.embed(anyList())).thenAnswer(invocation -> {
            List<?> texts = invocation.getArgument(0);
            return IntStream.range(0, texts.size()).mapToObj(i -> new float[]{i, 1f, 2f}).toList();
        });
        // 매퍼는 반영된 행 수를 돌려준다. 목 객체의 기본값은 0(= 반영 안 됨)이라 기본은 1 로 둔다.
        when(faqMapper.upsert(any(Faq.class))).thenReturn(1);
        when(faqMapper.updateBody(any(Faq.class))).thenReturn(1);
        when(caseMapper.upsert(any(ConsultationCase.class))).thenReturn(1);
        when(caseMapper.updateBody(any(ConsultationCase.class))).thenReturn(1);

        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(IngestService.class)).addAppender(logs);
    }

    @AfterEach
    void tearDown() {
        ((Logger) LoggerFactory.getLogger(IngestService.class)).detachAppender(logs);
        // 인터럽트 테스트가 남긴 인터럽트 상태가 다른 테스트로 새지 않게 한다.
        Thread.interrupted();
    }

    private IngestProperties properties(
            Path faqFile,
            Path caseFile,
            int batchSize,
            boolean dryRun,
            Duration batchDelay,
            Duration cooldown,
            int cooldownRetries,
            String searchQuery
    ) {
        return new IngestProperties(
                true,
                faqFile,
                caseFile,
                null,
                dryRun,
                batchSize,
                batchDelay,
                cooldown,
                cooldownRetries,
                3,
                "test-source",
                searchQuery,
                5
        );
    }

    private IngestService service(IngestProperties properties) {
        return service(properties, sleeps::add);
    }

    private IngestService service(IngestProperties properties, IngestService.Sleeper sleeper) {
        return new IngestService(properties, embeddingClient, faqMapper, caseMapper, transactionManager, sleeper);
    }

    private IngestService service(Path faqFile, Path caseFile, int batchSize, boolean dryRun) {
        return service(properties(faqFile, caseFile, batchSize, dryRun, Duration.ZERO, COOLDOWN, 2, null));
    }

    /** 429 상황 전용: 배치 사이 대기는 없고, 쿨다운 재시도 횟수를 정할 수 있다. */
    private IngestService rateLimitService(Path faqFile, int batchSize, int cooldownRetries) {
        return service(properties(faqFile, null, batchSize, false, Duration.ZERO, COOLDOWN, cooldownRetries, null));
    }

    private Path writeFaq(String... rows) throws Exception {
        Path file = dir.resolve("faq.csv");
        Files.writeString(file, FAQ_HEADER + String.join("", rows));
        return file;
    }

    private static String faqRow(String id, String title, String question) {
        return "\"" + id + "\",\"근로시간\",\"" + title + "\",\"" + question + "\",\"답변 " + id + "\"\r\n";
    }

    // MyBatis 가 필드에 직접 값을 채우는 객체라 생성자와 setter 가 모두 막혀 있어 리플렉션으로 만든다.
    private static EmbeddingState state(String sourceKey, String hash, String model, boolean present) {
        return state(sourceKey, hash, model, present, false);
    }

    private static EmbeddingState state(
            String sourceKey,
            String hash,
            String model,
            boolean present,
            boolean reviewed
    ) {
        EmbeddingState state = BeanUtils.instantiateClass(EmbeddingState.class);
        ReflectionTestUtils.setField(state, "sourceKey", sourceKey);
        ReflectionTestUtils.setField(state, "embeddingInputHash", hash);
        ReflectionTestUtils.setField(state, "embeddingModel", model);
        ReflectionTestUtils.setField(state, "embeddingPresent", present);
        ReflectionTestUtils.setField(state, "reviewed", reviewed);
        return state;
    }

    /** OpenAI SDK 가 429 응답에 대해 던지는 것과 같은 예외. message 는 SDK 가 응답 본문에서 가져오는 자리다. */
    private static RateLimitException rateLimit(String message) {
        return RateLimitException.builder()
                .headers(Headers.builder().build())
                .error(ErrorObject.builder().code("rate_limit").message(message).param("p").type("t").build())
                .build();
    }

    private List<String> logMessages(Level level) {
        return logs.list.stream()
                .filter(event -> event.getLevel().equals(level))
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }

    @Test
    @DisplayName("dry-run 은 임베딩 API 와 DB 를 전혀 사용하지 않는다")
    void dryRunTouchesNothing() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "제목2"));

        service(file, null, 2, true).run();

        verifyNoInteractions(embeddingClient, faqMapper, caseMapper, transactionManager);
    }

    @Test
    @DisplayName("새 행은 배치 단위로 임베딩해서 upsert 한다")
    void embedsNewRowsInBatches() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "제목2"), faqRow("3", "제목3", "질문3"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());

        service(file, null, 2, false).run(statsSink);

        verify(embeddingClient, times(2)).embed(anyList());
        ArgumentCaptor<Faq> captor = ArgumentCaptor.forClass(Faq.class);
        verify(faqMapper, times(3)).upsert(captor.capture());
        verify(faqMapper, never()).updateBody(any());

        Faq first = captor.getAllValues().get(0);
        assertThat(first.getSourceKey()).isEqualTo("1");
        assertThat(first.getEmbeddingModel()).isEqualTo("test-model");
        assertThat(first.getEmbeddingInput()).isEqualTo("제목1\n질문1");
        assertThat(first.getEmbeddingInputHash()).isEqualTo(EmbeddingInput.of("제목1", "질문1").sha256());
        assertThat(first.getSourceMetadata()).contains("title_question").contains("faq.csv");
        assertThat(first.getEmbedding()).hasSize(3);
        // 제목과 질문이 같은 행은 질문만 임베딩한다
        assertThat(captor.getAllValues().get(1).getEmbeddingInput()).isEqualTo("제목2");

        IngestStats stats = statsSink.get("faq");
        assertThat(stats.batches).isEqualTo(2);
        assertThat(stats.embeddingCalls).isEqualTo(2);
        assertThat(stats.embedded).isEqualTo(3);
        assertThat(stats.skipped).isZero();
        assertThat(stats.unchanged).isZero();
        assertThat(stats.protectedReviewed).isZero();
        assertThat(stats.failed).isZero();
    }

    @Test
    @DisplayName("해시와 모델이 같고 임베딩이 있는 행은 API 를 호출하지 않고 본문만 갱신한다")
    void skipsUnchangedRows() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        String hash = EmbeddingInput.of("제목1", "질문1").sha256();
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of(state("1", hash, "test-model", true)));

        service(file, null, 20, false).run(statsSink);

        verify(embeddingClient, never()).embed(anyList());
        verify(faqMapper).updateBody(any(Faq.class));
        verify(faqMapper, never()).upsert(any());
        IngestStats stats = statsSink.get("faq");
        assertThat(stats.skipped).isEqualTo(1);
        assertThat(stats.embedded).isZero();
        assertThat(stats.embeddingCalls).isZero();
    }

    @Test
    @DisplayName("본문 갱신이 0건이면(이미 같은 내용) skipped 가 아니라 unchanged 로 센다")
    void zeroUpdatedRowsAreCountedAsUnchanged() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "질문2"));
        String hash1 = EmbeddingInput.of("제목1", "질문1").sha256();
        String hash2 = EmbeddingInput.of("제목2", "질문2").sha256();
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of(
                state("1", hash1, "test-model", true),
                state("2", hash2, "test-model", true)
        ));
        // 첫 행은 실제로 바뀌었고(1건), 둘째 행은 이미 같은 내용이라 바뀐 게 없다(0건).
        when(faqMapper.updateBody(any(Faq.class))).thenReturn(1, 0);

        service(file, null, 20, false).run(statsSink);

        IngestStats stats = statsSink.get("faq");
        assertThat(stats.skipped).isEqualTo(1);
        assertThat(stats.unchanged).isEqualTo(1);
        assertThat(stats.embedded).isZero();
        assertThat(stats.failed).isZero();
    }

    @Test
    @DisplayName("모델이 바뀌었거나 임베딩이 비어 있거나 해시가 다르면 다시 임베딩한다")
    void reembedsWhenStateDiffers() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "질문2"), faqRow("3", "제목3", "질문3"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of(
                state("1", EmbeddingInput.of("제목1", "질문1").sha256(), "old-model", true),
                state("2", EmbeddingInput.of("제목2", "질문2").sha256(), "test-model", false),
                state("3", "다른 해시", "test-model", true)));

        service(file, null, 20, false).run();

        verify(embeddingClient, times(1)).embed(anyList());
        verify(faqMapper, times(3)).upsert(any(Faq.class));
        verify(faqMapper, never()).updateBody(any());
    }

    @Test
    @DisplayName("검수된 FAQ 행은 임베딩 호출과 DB 쓰기에서 모두 빠지고, 나머지 행만 처리한다")
    void reviewedFaqRowsAreNotTouched() throws Exception {
        Path file = writeFaq(
                faqRow("1", "제목1", "질문1"),   // 검수됨, 입력이 달라져서 원래라면 다시 임베딩할 행
                faqRow("2", "제목2", "질문2"),   // 검수됨, 입력이 같아서 원래라면 본문만 갱신할 행
                faqRow("3", "제목3", "질문3"));  // 평범한 새 행
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of(
                state("1", "다른 해시", "test-model", true, true),
                state("2", EmbeddingInput.of("제목2", "질문2").sha256(), "test-model", true, true)));

        service(file, null, 20, false).run(statsSink);

        // 임베딩 API 는 검수되지 않은 3번 행 하나만 보낸다.
        verify(embeddingClient, times(1)).embed(List.of("제목3\n질문3"));
        ArgumentCaptor<Faq> upserted = ArgumentCaptor.forClass(Faq.class);
        verify(faqMapper, times(1)).upsert(upserted.capture());
        assertThat(upserted.getValue().getSourceKey()).isEqualTo("3");
        verify(faqMapper, never()).updateBody(any());

        IngestStats stats = statsSink.get("faq");
        assertThat(stats.protectedReviewed).isEqualTo(2);
        assertThat(stats.embedded).isEqualTo(1);
        assertThat(stats.skipped).isZero();
        assertThat(stats.failed).isZero();
    }

    @Test
    @DisplayName("배치의 모든 행이 검수된 행이면 임베딩 호출도, 트랜잭션도, 배치 대기도 없다")
    void batchOfOnlyReviewedRowsDoesNothing() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "질문2"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of(
                state("1", "h", "test-model", true, true),
                state("2", "h", "test-model", true, true)
        ));

        service(properties(file, null, 20, false, Duration.ofMillis(500), COOLDOWN, 2, null)).run(statsSink);

        verify(embeddingClient, never()).embed(anyList());
        verify(faqMapper, never()).upsert(any());
        verify(faqMapper, never()).updateBody(any());
        verify(transactionManager, never()).getTransaction(any());
        assertThat(sleeps).isEmpty();
        assertThat(statsSink.get("faq").protectedReviewed).isEqualTo(2);
    }

    @Test
    @DisplayName("검수된 행의 경고 로그에는 source_key 만 남고 본문(제목, 질문, 답변)은 남지 않는다")
    void reviewedRowWarningLogsOnlySourceKey() throws Exception {
        Path file = writeFaq(faqRow("77", "비밀제목", "비밀질문"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of(state("77", "h", "test-model", true, true)));

        service(file, null, 20, false).run();

        List<String> warnings = logMessages(Level.WARN);
        assertThat(warnings).anySatisfy(message -> assertThat(message).contains("검수된 행").contains("source_key=77"));
        assertThat(warnings).noneSatisfy(message -> assertThat(message).contains("비밀제목").contains("비밀질문"));
        assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage())
                .doesNotContain("비밀제목").doesNotContain("비밀질문").doesNotContain("답변 77"));
    }

    @Test
    @DisplayName("FAQ upsert 가 0건이면(조회 뒤에 검수된 경쟁 상황) embedded 가 아니라 protectedReviewed 로 센다")
    void zeroUpsertIsCountedAsProtected() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "질문2"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        when(faqMapper.upsert(any(Faq.class))).thenReturn(1, 0);

        service(file, null, 20, false).run(statsSink);

        IngestStats stats = statsSink.get("faq");
        assertThat(stats.embedded).isEqualTo(1);
        assertThat(stats.protectedReviewed).isEqualTo(1);
        assertThat(stats.failed).isZero();
        // 임베딩은 이미 호출했으므로 호출 횟수에는 잡힌다.
        assertThat(stats.embeddingCalls).isEqualTo(1);
    }

    @Test
    @DisplayName("트랜잭션이 실패하면 그 배치의 행은 embedded/skipped 로 세지 않고 failed 로만 센다")
    void rolledBackBatchIsNotCountedAsWritten() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "질문2"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        // 첫 행은 쓰였지만 둘째 행에서 실패하면 트랜잭션 전체가 롤백된다.
        when(faqMapper.upsert(any(Faq.class))).thenReturn(1).thenThrow(new IllegalStateException("db 오류"));

        IngestService service = service(file, null, 20, false);

        assertThatThrownBy(() -> service.run(statsSink)).isInstanceOf(IngestFailedException.class);
        IngestStats stats = statsSink.get("faq");
        assertThat(stats.embedded).isZero();
        assertThat(stats.skipped).isZero();
        assertThat(stats.failed).isEqualTo(2);
    }

    @Test
    @DisplayName("필수 값이 없는 행과 id 가 중복된 행은 건너뛴다")
    void skipsInvalidAndDuplicateRows() throws Exception {
        Path file = writeFaq(
                faqRow("1", "제목1", "질문1"),
                faqRow("2", "제목2", "#NAME"),
                faqRow("1", "중복 제목", "중복 질문"),
                faqRow("", "id 없음", "질문"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());

        service(file, null, 20, false).run();

        ArgumentCaptor<Faq> captor = ArgumentCaptor.forClass(Faq.class);
        verify(faqMapper, times(1)).upsert(captor.capture());
        assertThat(captor.getValue().getSourceKey()).isEqualTo("1");
        assertThat(captor.getValue().getTitle()).isEqualTo("제목1");
    }

    @Test
    @DisplayName("배치가 실패하면 거기서 멈추고 앞선 배치만 반영된 채 예외를 던진다")
    void stopsAtFailedBatch() throws Exception {
        Path file = writeFaq(
                faqRow("1", "제목1", "질문1"),
                faqRow("2", "제목2", "질문2"),
                faqRow("3", "제목3", "질문3"),
                faqRow("4", "제목4", "질문4"),
                faqRow("5", "제목5", "질문5"),
                faqRow("6", "제목6", "질문6")
        );
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        when(embeddingClient.embed(anyList()))
                .thenReturn(List.of(new float[]{1f, 1f, 1f}, new float[]{1f, 1f, 1f}))
                .thenThrow(new IllegalStateException("임베딩 응답 개수가 요청과 다릅니다."));

        IngestService service = service(file, null, 2, false);

        assertThatThrownBy(() -> service.run(statsSink))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("배치 2");
        verify(embeddingClient, times(2)).embed(anyList());
        verify(faqMapper, times(2)).upsert(any(Faq.class));
        IngestStats stats = statsSink.get("faq");
        assertThat(stats.embedded).isEqualTo(2);
        assertThat(stats.failed).isEqualTo(2);
        // 같은 오류가 아니면(429 아님) 쉬지 않는다.
        assertThat(sleeps).isEmpty();
    }

    @Test
    @DisplayName("상담 사례는 source_name 으로 조회하고 질문이 없는 행은 제목만 임베딩한다")
    void ingestsCases() throws Exception {
        Path file = dir.resolve("case.csv");
        Files.writeString(file, CASE_HEADER
                + "\"10\",\"제목 A\",\"#NAME\",\"답변 A\",\"2020-02-01\",\"문서-1\"\r\n"
                + "\"11\",\"제목 B\",\"질문 B\",\"답변 B\",\"\",\"\"\r\n");
        when(caseMapper.findEmbeddingStates(eq("test-source"), anyList())).thenReturn(List.of());

        service(null, file, 20, false).run();

        ArgumentCaptor<ConsultationCase> captor = ArgumentCaptor.forClass(ConsultationCase.class);
        verify(caseMapper, times(2)).upsert(captor.capture());
        ConsultationCase first = captor.getAllValues().get(0);
        assertThat(first.getSourceName()).isEqualTo("test-source");
        assertThat(first.getQuestion()).isNull();
        assertThat(first.getEmbeddingInput()).isEqualTo("제목 A");
        assertThat(first.getAnsweredAt()).hasToString("2020-02-01");
        assertThat(first.getDocNo()).isEqualTo("문서-1");
        assertThat(first.getSourceMetadata()).contains("title_only");
        ConsultationCase second = captor.getAllValues().get(1);
        assertThat(second.getAnsweredAt()).isNull();
        assertThat(second.getDocNo()).isNull();
        verifyNoInteractions(faqMapper);
    }

    @Test
    @DisplayName("상담 사례는 검수 개념이 없어 reviewed 가 false 인 행도 평소처럼 처리한다")
    void caseRowsAreNeverProtected() throws Exception {
        Path file = dir.resolve("case.csv");
        Files.writeString(file, CASE_HEADER + "\"10\",\"제목 A\",\"질문 A\",\"답변 A\",\"\",\"\"\r\n");
        when(caseMapper.findEmbeddingStates(eq("test-source"), anyList())).thenReturn(List.of(
                state("10", EmbeddingInput.of("제목 A", "질문 A").sha256(), "test-model", true, false)));
        when(caseMapper.updateBody(any(ConsultationCase.class))).thenReturn(0);

        service(null, file, 20, false).run(statsSink);

        verify(caseMapper).updateBody(any(ConsultationCase.class));
        IngestStats stats = statsSink.get("case");
        assertThat(stats.unchanged).isEqualTo(1);
        assertThat(stats.protectedReviewed).isZero();
    }

    @Test
    @DisplayName("한 배치 안에서는 조회, 임베딩, 반영 순서로 진행한다")
    void orderWithinBatch() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());

        service(file, null, 20, false).run();

        InOrder order = inOrder(faqMapper, embeddingClient);
        order.verify(faqMapper).findEmbeddingStates(anyList());
        order.verify(embeddingClient).embed(anyList());
        order.verify(faqMapper).upsert(any(Faq.class));
    }

    @Test
    @DisplayName("배치 사이 대기는 임베딩을 호출한 배치 뒤에 batch-delay 만큼 한다")
    void pausesBetweenEmbeddedBatches() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "질문2"), faqRow("3", "제목3", "질문3"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());

        service(properties(file, null, 2, false, Duration.ofMillis(500), COOLDOWN, 2, null)).run();

        assertThat(sleeps).containsExactly(Duration.ofMillis(500), Duration.ofMillis(500));
    }

    // ---- 429(요청 한도 초과) 쿨다운 재시도 ----

    @Test
    @DisplayName("429 로 실패하면 cooldown 만큼 쉰 뒤 같은 배치를 다시 보내 성공하면 이어서 진행한다")
    void retriesSameBatchAfterCooldownOn429() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "질문2"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        when(embeddingClient.embed(anyList()))
                .thenThrow(rateLimit("한도 초과"))
                .thenReturn(List.of(new float[]{1f, 1f, 1f}, new float[]{2f, 2f, 2f}));

        service(properties(file, null, 20, false, Duration.ofMillis(500), COOLDOWN, 2, null)).run(statsSink);

        // 쿨다운 한 번, 그 뒤 정상 배치 사이 대기 한 번
        assertThat(sleeps).containsExactly(COOLDOWN, Duration.ofMillis(500));
        verify(embeddingClient, times(2)).embed(anyList());
        // 같은 배치를 다시 조회하지 않고 임베딩 요청만 다시 보낸다.
        verify(faqMapper, times(1)).findEmbeddingStates(anyList());
        verify(faqMapper, times(2)).upsert(any(Faq.class));
        IngestStats stats = statsSink.get("faq");
        assertThat(stats.embedded).isEqualTo(2);
        assertThat(stats.failed).isZero();
        // 실패한 시도도 실제로 보낸 요청이라 호출 횟수에 포함한다.
        assertThat(stats.embeddingCalls).isEqualTo(2);
    }

    @Test
    @DisplayName("다른 예외로 감싸져 있어도 원인이 429 이면 같은 방식으로 재시도한다")
    void retriesWhen429IsWrapped() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        when(embeddingClient.embed(anyList()))
                .thenThrow(new RuntimeException("감싼 예외", rateLimit("한도 초과")))
                .thenReturn(List.of(new float[]{1f, 1f, 1f}));

        service(file, null, 20, false).run(statsSink);

        assertThat(sleeps).containsExactly(COOLDOWN);
        verify(embeddingClient, times(2)).embed(anyList());
        assertThat(statsSink.get("faq").embedded).isEqualTo(1);
    }

    @Test
    @DisplayName("재시도를 모두 쓰고도 429 이면 배치 실패로 보고 멈춘다")
    void abortsWhenRateLimitRetriesAreExhausted() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"), faqRow("2", "제목2", "질문2"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        when(embeddingClient.embed(anyList())).thenThrow(rateLimit("한도 초과"));

        IngestService service = rateLimitService(file, 20, 2);

        assertThatThrownBy(() -> service.run(statsSink))
                .isInstanceOf(IngestFailedException.class)
                .hasMessageContaining("배치 1")
                .hasCauseInstanceOf(RateLimitException.class);
        // 처음 한 번 + 재시도 2번 = 3번 보내고, 그 사이 쿨다운은 2번
        verify(embeddingClient, times(3)).embed(anyList());
        assertThat(sleeps).containsExactly(COOLDOWN, COOLDOWN);
        verify(faqMapper, never()).upsert(any());
        IngestStats stats = statsSink.get("faq");
        assertThat(stats.failed).isEqualTo(2);
        assertThat(stats.embedded).isZero();
        assertThat(stats.embeddingCalls).isEqualTo(3);
    }

    @Test
    @DisplayName("rate-limit-retries 가 0 이면 429 에서도 쉬지 않고 바로 멈춘다")
    void noCooldownRetryWhenRetriesIsZero() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        when(embeddingClient.embed(anyList())).thenThrow(rateLimit("한도 초과"));

        IngestService service = rateLimitService(file, 20, 0);

        assertThatThrownBy(service::run).isInstanceOf(IngestFailedException.class);
        verify(embeddingClient, times(1)).embed(anyList());
        assertThat(sleeps).isEmpty();
    }

    @Test
    @DisplayName("429 가 아닌 오류는 쉬지 않고 바로 실패한다")
    void nonRateLimitErrorsFailImmediatelyWithoutCooldown() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        List<RuntimeException> errors = List.of(
                new IllegalStateException("임베딩 응답 개수가 요청과 다릅니다."),
                InternalServerException.builder().statusCode(500).headers(Headers.builder().build()).build(),
                new OpenAIIoException("연결 실패"));

        for (RuntimeException error : errors) {
            sleeps.clear();
            clearInvocations(embeddingClient);
            // 앞 반복에서 예외를 던지도록 정해 둔 상태라 when(...) 으로 다시 정하면 그 호출에서 예외가 난다. doThrow 를 쓴다.
            doThrow(error).when(embeddingClient).embed(anyList());

            IngestService service = rateLimitService(file, 20, 2);

            assertThatThrownBy(service::run).isInstanceOf(IngestFailedException.class);
            verify(embeddingClient, times(1)).embed(anyList());
            assertThat(sleeps).as(error.getClass().getSimpleName()).isEmpty();
        }
    }

    @Test
    @DisplayName("isRateLimited: 상태 코드 429 의 SDK 예외만 true, 원인 사슬 안에 있어도 찾아낸다")
    void detectsRateLimit() {
        assertThat(IngestService.isRateLimited(rateLimit("x"))).isTrue();
        assertThat(IngestService.isRateLimited(
                new RuntimeException("a", new RuntimeException("b", rateLimit("x")))
        )).isTrue();
        assertThat(IngestService.isRateLimited(
                InternalServerException.builder().statusCode(500).headers(Headers.builder().build()).build()
        )).isFalse();
        assertThat(IngestService.isRateLimited(new OpenAIIoException("연결 실패"))).isFalse();
        assertThat(IngestService.isRateLimited(new IllegalStateException("429 라고 적혀 있어도 SDK 예외가 아니다"))).isFalse();
    }

    // ---- 중단(인터럽트) ----

    @Test
    @DisplayName("배치 반영 뒤 대기 중에 중단되면 반영된 배치를 실패로 세지 않고 중단으로 끝낸다")
    void interruptAfterCommitIsNotCountedAsFailure() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        IngestService service = service(
                properties(file, null, 20, false, Duration.ofMillis(500), COOLDOWN, 2, null),
                duration -> {
                    throw new InterruptedException();
                });

        assertThatThrownBy(() -> service.run(statsSink))
                .isInstanceOf(IngestFailedException.class)
                .hasMessageContaining("중단");
        verify(faqMapper, times(1)).upsert(any(Faq.class));
        IngestStats stats = statsSink.get("faq");
        assertThat(stats.embedded).isEqualTo(1);
        assertThat(stats.failed).isZero();
        assertThat(Thread.currentThread().isInterrupted()).as("인터럽트 상태를 되살린다").isTrue();
    }

    @Test
    @DisplayName("429 쿨다운 대기 중에 중단되면 실패로 세지 않고 DB 에도 쓰지 않은 채 중단으로 끝낸다")
    void interruptDuringCooldownIsNotCountedAsFailure() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        when(embeddingClient.embed(anyList())).thenThrow(rateLimit("한도 초과"));
        IngestService service = service(
                properties(file, null, 20, false, Duration.ZERO, COOLDOWN, 2, null),
                duration -> {
                    throw new InterruptedException();
                });

        assertThatThrownBy(() -> service.run(statsSink))
                .isInstanceOf(IngestFailedException.class)
                .hasMessageContaining("중단");
        verify(embeddingClient, times(1)).embed(anyList());
        verify(faqMapper, never()).upsert(any());
        assertThat(statsSink.get("faq").failed).isZero();
        assertThat(Thread.currentThread().isInterrupted()).isTrue();
    }

    // ---- 검색 질문 ----

    @Test
    @DisplayName("공백뿐인 검색 질문(전각 공백, NBSP 포함)과 빈 문자열은 임베딩 호출 없이 명확한 메시지로 거부한다")
    void rejectsBlankSearchQuery() {
        for (String blank : List.of("", "   ", "\t\n", "　　", "   ")) {
            IngestService service = service(properties(null, null, 20, false, Duration.ZERO, COOLDOWN, 2, blank));

            assertThatThrownBy(service::run)
                    .as("query=[%s]", blank.replace("　", "<U+3000>").replace(" ", "<NBSP>"))
                    .isInstanceOf(IngestFailedException.class)
                    .hasMessageContaining("ingest.search-query");
        }
        verifyNoInteractions(embeddingClient, faqMapper, caseMapper, transactionManager);
    }

    @Test
    @DisplayName("검색 질문을 지정하지 않으면(null) 검색하지 않는다")
    void noSearchWhenQueryIsNull() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());

        service(file, null, 20, false).run();

        verify(faqMapper, never()).search(any(), anyInt(), anyBoolean());
        verify(caseMapper, never()).search(any(), anyInt(), anyBoolean());
    }

    @Test
    @DisplayName("검색 질문은 공백을 정리해서 한 번 임베딩하고 두 테이블에서 검색한다")
    void searchesWithNormalizedQuery() {
        IngestService service = service(properties(
                null,
                null,
                20,
                false,
                Duration.ZERO,
                COOLDOWN,
                2,
                "  연차   휴가는　며칠인가요? "
        ));

        service.run();

        verify(embeddingClient).embed(List.of("연차 휴가는 며칠인가요?"));
        verify(faqMapper).search(any(float[].class), eq(5), eq(false));
        verify(caseMapper).search(any(float[].class), eq(5), eq(false));
    }

    // ---- 예외 설명(describe): 외부 라이브러리 메시지는 로그에 남기지 않는다 ----

    @Test
    @DisplayName("describe: DB 오류 메시지(행 내용이 들어갈 수 있음)는 빼고 SQLState 만 남긴다")
    void describeHidesSqlMessage() {
        SQLException sql = new SQLException("Failing row contains (1, " + MARKER + ", [0.1,0.2])", "23514");
        RuntimeException wrapped = new RuntimeException("### Error updating database. Cause: " + sql.getMessage(), sql);

        String description = IngestService.describe(wrapped);

        assertThat(description).isEqualTo("RuntimeException <- SQLException[sqlState=23514]");
        assertThat(description).doesNotContain(MARKER).doesNotContain("0.1");
    }

    @Test
    @DisplayName("describe: 임베딩 SDK 예외는 클래스 이름과 HTTP 상태 코드만 남기고 메시지는 남기지 않는다")
    void describeHidesEmbeddingExceptionMessage() {
        assertThat(IngestService.describe(rateLimit(MARKER))).isEqualTo("RateLimitException[status=429]");
        assertThat(IngestService.describe(new OpenAIIoException(MARKER))).isEqualTo("OpenAIIoException");
        assertThat(IngestService.describe(
                InternalServerException.builder().statusCode(503).headers(Headers.builder().build())
                        .error(ErrorObject.builder().code("c").message(MARKER).param("p").type("t").build()).build()))
                .isEqualTo("InternalServerException[status=503]");
    }

    @Test
    @DisplayName("describe: 최상위든 원인 사슬 깊은 곳이든 외부 예외 메시지의 표식은 결과에 없다")
    void describeNeverContainsMessageMarker() {
        List<Throwable> errors = List.of(
                new RuntimeException(MARKER),
                new IllegalStateException(MARKER),
                rateLimit(MARKER),
                new OpenAIIoException(MARKER),
                new SQLException(MARKER, "23514"),
                // 가짜 예외가 다른 예외 안쪽(원인)에 있는 경우
                new RuntimeException("바깥", new RuntimeException("가운데", rateLimit(MARKER))),
                new RuntimeException("바깥", new RuntimeException(MARKER, new SQLException(MARKER, "08006"))),
                new IngestFailedException("배치 1 실패로 적재를 중단합니다.", new OpenAIIoException(MARKER)),
                new IngestFailedException("배치 1 실패로 적재를 중단합니다.", rateLimit(MARKER)));

        for (Throwable error : errors) {
            assertThat(IngestService.describe(error)).as(error.toString()).doesNotContain(MARKER);
        }
    }

    @Test
    @DisplayName("describe: 우리가 직접 쓴 IngestFailedException 문구는 그대로 남겨 원인을 알 수 있게 한다")
    void describeKeepsOwnMessages() {
        String description = IngestService.describe(
                new IngestFailedException("배치 2 실패로 적재를 중단합니다.", rateLimit(MARKER))
        );

        assertThat(description).isEqualTo(
                "IngestFailedException: 배치 2 실패로 적재를 중단합니다. <- RateLimitException[status=429]"
        );
        assertThat(IngestService.describe(new IngestFailedException("x".repeat(1000))).length()).isLessThan(400);
    }

    @Test
    @DisplayName("describe: 원인이 서로를 가리키는 순환이어도 끝난다")
    void describeStopsOnCyclicCauses() {
        RuntimeException a = new RuntimeException("a");
        RuntimeException b = new RuntimeException("b");
        a.initCause(b);
        b.initCause(a);

        assertThat(IngestService.describe(a)).startsWith("RuntimeException <- RuntimeException");
    }

    @Test
    @DisplayName("배치 실패 로그에는 임베딩 예외 메시지가 남지 않고, 스택 트레이스도 붙지 않는다")
    void batchFailureLogHidesExceptionMessage() throws Exception {
        Path file = writeFaq(faqRow("1", "제목1", "질문1"));
        when(faqMapper.findEmbeddingStates(anyList())).thenReturn(List.of());
        when(embeddingClient.embed(anyList())).thenThrow(rateLimit(MARKER));

        // 재시도를 1번 두어 "쉬고 다시 시도합니다" 경고 로그와 최종 실패 로그가 모두 남게 한다.
        IngestService service = rateLimitService(file, 20, 1);

        assertThatThrownBy(service::run).isInstanceOf(IngestFailedException.class);
        assertThat(sleeps).containsExactly(COOLDOWN);
        assertThat(logMessages(Level.WARN)).anySatisfy(message -> assertThat(message).contains("요청 한도 초과(429)"));
        assertThat(logs.list).isNotEmpty();
        assertThat(logs.list).allSatisfy(event -> {
            assertThat(event.getFormattedMessage()).doesNotContain(MARKER);
            assertThat(event.getThrowableProxy()).isNull();
        });
        assertThat(logMessages(Level.ERROR))
                .anySatisfy(message -> assertThat(message).contains("RateLimitException[status=429]"));
    }
}
