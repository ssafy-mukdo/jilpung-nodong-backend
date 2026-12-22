package com.ssafy.jilpungnodong.service;

import java.io.IOException;
import java.util.Arrays;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.PropertySourcesPropertyResolver;
import org.springframework.core.io.FileSystemResource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 채팅 답변 모드의 기본값을 확인한다. 테스트 yaml 이 main yaml 을 가리므로 main 설정은 파일 경로로 직접 읽는다.
 */
class ChatAnswerModeDefaultTest {

    private static final String KEY = "app.chat.answer-mode";

    @Test
    @DisplayName("설정이 없을 때 쓰는 코드 기본값은 optimized 이다")
    void codeDefaultIsOptimized() {
        Value value = Arrays.stream(ChatStreamService.class.getDeclaredConstructors())
                .flatMap(constructor -> Arrays.stream(constructor.getParameters()))
                .filter(parameter -> parameter.getType() == ChatStreamService.AnswerMode.class)
                .map(parameter -> parameter.getAnnotation(Value.class))
                .findFirst()
                .orElseThrow();

        assertThat(value.value()).isEqualTo("${app.chat.answer-mode:optimized}");
    }

    @Test
    @DisplayName("main 설정은 기본이 optimized 이고 CHAT_ANSWER_MODE=baseline 이면 baseline 이다")
    void mainYamlDefaultsToOptimizedAndCanBeSwitchedToBaseline() throws IOException {
        MutablePropertySources sources = new MutablePropertySources();
        new YamlPropertySourceLoader()
                .load("main", new FileSystemResource("src/main/resources/application.yaml"))
                .forEach(sources::addLast);
        PropertySourcesPropertyResolver resolver = new PropertySourcesPropertyResolver(sources);

        assertThat(resolver.getProperty(KEY)).isEqualTo("optimized");

        sources.addFirst(new MapPropertySource("env", Map.of("CHAT_ANSWER_MODE", "baseline")));

        assertThat(resolver.getProperty(KEY)).isEqualTo("baseline");
    }
}
