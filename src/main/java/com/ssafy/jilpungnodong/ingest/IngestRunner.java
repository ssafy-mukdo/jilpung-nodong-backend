package com.ssafy.jilpungnodong.ingest;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * --ingest.enabled=true 로 실행했을 때만 만들어진다. 적재가 끝나면 서버를 계속 띄워 두지 않고 프로세스를 종료한다
 * (성공 0, 실패 1).
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "ingest", name = "enabled", havingValue = "true")
@RequiredArgsConstructor
public class IngestRunner implements ApplicationRunner {

    private static final String API_KEY_PROPERTY = "spring.ai.openai.api-key";

    private final IngestService ingestService;
    private final IngestProperties properties;
    private final Environment environment;
    private final ApplicationContext context;

    @Override
    public void run(ApplicationArguments args) {
        int code = execute();
        System.exit(SpringApplication.exit(context, () -> code));
    }

    /** 적재를 실행하고 종료 코드(성공 0, 실패 1)를 돌려준다. System.exit 를 부르지 않아 테스트할 수 있다. */
    int execute() {
        // dry-run 은 임베딩 API 를 쓰지 않으므로 키가 없어도 된다. 그 외에는 첫 API 호출에서 헛되이 실패하기 전에 막는다.
        if (!properties.dryRun() && isApiKeyMissing(environment)) {
            // 키 값은 절대 출력하지 않는다. 환경 변수 이름만 알려 준다.
            log.error("GMS_KEY 환경 변수가 설정되지 않았습니다. 임베딩 API 키를 환경 변수 GMS_KEY 로 설정한 뒤 다시 실행하세요.");
            return 1;
        }
        try {
            ingestService.run();
            log.info("적재 작업이 끝났습니다.");
            return 0;
        } catch (Exception e) {
            // 스택 트레이스에는 SDK 응답 본문이나 DB 오류의 행 내용이 섞일 수 있어 describe 로 걸러 낸 설명만 남긴다.
            log.error("적재 작업이 실패했습니다. {}", IngestService.describe(e));
            return 1;
        }
    }

    /**
     * 임베딩 API 키가 비어 있거나, application.yaml 의 ${GMS_KEY} 가 환경 변수를 찾지 못해 풀리지 않은 채 남아 있으면 true.
     *
     * Environment.getProperty 는 풀 수 없는 ${...} 를 만나면 예외를 던질 수 있어서, 풀지 못한 값을 그대로 돌려주는
     * Binder 로 읽는다. 읽다가 예외가 나도 "설정되지 않음"으로 본다.
     */
    static boolean isApiKeyMissing(Environment environment) {
        try {
            String apiKey = Binder.get(environment).bind(API_KEY_PROPERTY, String.class).orElse(null);
            return apiKey == null || apiKey.isBlank() || apiKey.startsWith("${");
        } catch (RuntimeException e) {
            return true;
        }
    }
}
