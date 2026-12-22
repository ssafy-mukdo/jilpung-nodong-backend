package com.ssafy.jilpungnodong.service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PropertySourcesPlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.FileSystemResource;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

class ModelPricingPropertiesTest {

    @Test
    void bindsTheRatesInTheMainApplicationYaml() throws IOException {
        // 테스트 classpath 의 application.yaml 이 main 설정을 가리므로 파일 경로로 직접 읽는다.
        var sources = new YamlPropertySourceLoader()
                .load("main", new FileSystemResource("src/main/resources/application.yaml"));
        ModelPricingProperties pricing = new Binder(ConfigurationPropertySources.from(sources))
                .bind("app.pricing", ModelPricingProperties.class)
                .get();

        assertRate(pricing, "gpt-4.1-mini", "0.40", "1.60");
        assertRate(pricing, "text-embedding-3-small", "0.02", "0");
        assertRate(pricing, "gemini-decision-1", "0.10", "0");
        assertRate(pricing, "jev-1.16.0", "0.042", "0");
    }

    @Test
    void hasARateForTheConfiguredChatAndEmbeddingModels() throws IOException {
        var sources = new YamlPropertySourceLoader()
                .load("main", new FileSystemResource("src/main/resources/application.yaml"));
        // ${ENV:기본값} 은 실행 환경의 환경변수와 무관하게 yaml 에 적힌 기본값으로 해석한다.
        Binder binder = new Binder(
                ConfigurationPropertySources.from(sources), new PropertySourcesPlaceholdersResolver(sources));
        ModelPricingProperties pricing = binder.bind("app.pricing", ModelPricingProperties.class).get();

        for (String property : List.of("spring.ai.openai.chat.model", "spring.ai.openai.embedding.model")) {
            assertThat(pricing.models()).containsKey(binder.bind(property, String.class).get());
        }
    }

    @Test
    void treatsMissingModelsAsEmptyAndRejectsNegativeRates() {
        assertThat(new ModelPricingProperties(null).models()).isEmpty();
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ModelPricingProperties.Rate(new BigDecimal("-0.01"), BigDecimal.ZERO));
        assertThatIllegalArgumentException()
                .isThrownBy(() -> new ModelPricingProperties.Rate(BigDecimal.ZERO, new BigDecimal("-0.01")));
    }

    private static void assertRate(ModelPricingProperties pricing, String model, String input, String output) {
        assertThat(pricing.models()).containsKey(model);
        assertThat(pricing.models().get(model).inputPerMillion()).isEqualByComparingTo(input);
        assertThat(pricing.models().get(model).outputPerMillion()).isEqualByComparingTo(output);
    }
}
