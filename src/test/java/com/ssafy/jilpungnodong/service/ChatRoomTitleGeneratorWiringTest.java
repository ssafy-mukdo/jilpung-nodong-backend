package com.ssafy.jilpungnodong.service;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * app.chat.room-title.llm-enabled 값에 따라 실제 스프링 컨텍스트에서 어느 생성기 빈이 만들어지는지 확인한다.
 * 어느 경우에도 generate() 는 부르지 않는다(실제 모델 호출 방지).
 */
class ChatRoomTitleGeneratorWiringTest {

    @Nested
    @SpringBootTest
    class LlmDisabled {

        @Autowired ApplicationContext context;

        @Test
        @DisplayName("테스트 기본 설정(llm-enabled=false)에서는 대체 제목 생성기 하나만 만들어진다")
        void usesFallbackGenerator() {
            assertThat(context.getBeansOfType(ChatRoomTitleGenerator.class).values())
                    .hasSize(1)
                    .allSatisfy(bean -> assertThat(bean).isInstanceOf(FallbackChatRoomTitleGenerator.class));
        }
    }

    @Nested
    @SpringBootTest(properties = "app.chat.room-title.llm-enabled=true")
    class LlmEnabled {

        @Autowired ApplicationContext context;

        @Test
        @DisplayName("llm-enabled=true 이면 LLM 생성기 하나만 만들어지고, 대체 생성기 빈은 없다")
        void usesLlmGenerator() {
            assertThat(context.getBeansOfType(ChatRoomTitleGenerator.class).values())
                    .hasSize(1)
                    .allSatisfy(bean -> assertThat(bean).isInstanceOf(LlmChatRoomTitleGenerator.class));
            assertThat(context.getBeansOfType(FallbackChatRoomTitleGenerator.class)).isEmpty();
        }
    }

    @Nested
    @SpringBootTest(properties = {
            "app.chat.room-title.llm-enabled=true",
            "spring.ai.model.chat=none",
            "spring.ai.chat.client.enabled=false",
            "spring.ai.mcp.client.enabled=false"
    })
    class LlmEnabledWithoutChatModel {

        @Autowired ApplicationContext context;
        @Autowired ChatRoomTitleGenerator generator;

        @Test
        @DisplayName("채팅 모델과 ChatClient.Builder 빈이 없어도 컨텍스트가 뜨고, 생성기는 모델 없이 대체 제목만 돌려준다")
        void startsWithoutChatModel() {
            assertThat(context.getBeansOfType(ChatClient.Builder.class)).isEmpty();
            assertThat(generator).isInstanceOf(LlmChatRoomTitleGenerator.class);
            // 모델이 없으면 네트워크를 쓰지 않고 곧바로 대체 제목이 나온다.
            assertThat(generator.generate("연차 수당은 어떻게 계산하나요?")).isEqualTo("연차 수당은 어떻게 계산하나요?");
        }
    }
}
