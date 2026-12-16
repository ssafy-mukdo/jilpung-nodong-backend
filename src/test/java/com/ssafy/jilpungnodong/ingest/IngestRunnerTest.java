package com.ssafy.jilpungnodong.ingest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Duration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.env.MockEnvironment;

class IngestRunnerTest {

    private static final String API_KEY_PROPERTY = "spring.ai.openai.api-key";

    private final IngestService ingestService = mock(IngestService.class);
    private final ApplicationContext context = mock(ApplicationContext.class);

    private static IngestProperties properties(boolean dryRun) {
        return new IngestProperties(
                true,
                null,
                null,
                null,
                dryRun,
                20,
                Duration.ZERO,
                Duration.ZERO,
                2,
                3,
                "test-source",
                null,
                5
        );
    }

    private IngestRunner runner(boolean dryRun, MockEnvironment environment) {
        return new IngestRunner(ingestService, properties(dryRun), environment, context);
    }

    @Test
    @DisplayName("키가 아예 없거나 비어 있거나 공백뿐이면 설정되지 않은 것으로 본다")
    void missingWhenUnsetOrBlank() {
        assertThat(IngestRunner.isApiKeyMissing(new MockEnvironment())).isTrue();
        assertThat(IngestRunner.isApiKeyMissing(new MockEnvironment().withProperty(API_KEY_PROPERTY, ""))).isTrue();
        assertThat(IngestRunner.isApiKeyMissing(new MockEnvironment().withProperty(API_KEY_PROPERTY, "   "))).isTrue();
    }

    @Test
    @DisplayName("application.yaml 의 ${GMS_KEY} 가 풀리지 않은 채 남은 경우도 설정되지 않은 것으로 본다")
    void missingWhenPlaceholderIsUnresolved() {
        // 존재하지 않는 환경 변수를 가리키는 자리 표시자 때문에 예외가 나도 "없음"으로 처리해야 한다.
        assertThat(IngestRunner.isApiKeyMissing(
                new MockEnvironment().withProperty(API_KEY_PROPERTY, "${GMS_KEY}"))).isTrue();
        assertThat(IngestRunner.isApiKeyMissing(
                new MockEnvironment().withProperty(API_KEY_PROPERTY, "${없는_이름}"))).isTrue();
    }

    @Test
    @DisplayName("값이 들어 있으면 설정된 것으로 본다(값 자체는 확인하지 않는다)")
    void presentWhenValueExists() {
        assertThat(IngestRunner.isApiKeyMissing(
                new MockEnvironment().withProperty(API_KEY_PROPERTY, "dummy-value-not-a-real-key"))).isFalse();
    }

    @Test
    @DisplayName("키가 없고 dry-run 이 아니면 적재를 시작하지 않고 종료 코드 1 을 돌려준다")
    void failsFastWithoutApiKey() {
        int code = runner(false, new MockEnvironment()).execute();

        assertThat(code).isEqualTo(1);
        verifyNoInteractions(ingestService);
    }

    @Test
    @DisplayName("키가 풀리지 않은 자리 표시자여도 dry-run 이 아니면 종료 코드 1 이다")
    void failsFastWithUnresolvedPlaceholder() {
        MockEnvironment environment = new MockEnvironment().withProperty(API_KEY_PROPERTY, "${GMS_KEY}");

        assertThat(runner(false, environment).execute()).isEqualTo(1);
        verify(ingestService, never()).run();
    }

    @Test
    @DisplayName("dry-run 은 임베딩 API 를 쓰지 않으므로 키가 없어도 진행한다")
    void dryRunDoesNotNeedApiKey() {
        int code = runner(true, new MockEnvironment()).execute();

        assertThat(code).isZero();
        verify(ingestService).run();
    }

    @Test
    @DisplayName("키가 있고 적재가 끝나면 종료 코드 0 이다")
    void returnsZeroOnSuccess() {
        MockEnvironment environment = new MockEnvironment().withProperty(
                API_KEY_PROPERTY,
                "dummy-value-not-a-real-key"
        );

        assertThat(runner(false, environment).execute()).isZero();
        verify(ingestService).run();
    }

    @Test
    @DisplayName("적재가 예외로 끝나면 종료 코드 1 이다")
    void returnsOneWhenIngestFails() {
        MockEnvironment environment = new MockEnvironment().withProperty(
                API_KEY_PROPERTY,
                "dummy-value-not-a-real-key"
        );
        doThrow(new IngestFailedException("배치 1 실패로 적재를 중단합니다.")).when(ingestService).run();

        assertThat(runner(false, environment).execute()).isEqualTo(1);
    }
}
