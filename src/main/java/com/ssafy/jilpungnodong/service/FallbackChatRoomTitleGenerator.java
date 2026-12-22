package com.ssafy.jilpungnodong.service;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * 모델을 부르지 않고 질문을 잘라 제목으로 쓴다. app.chat.room-title.llm-enabled=false 일 때만 쓰이고(테스트 설정),
 * 켜져 있으면 LlmChatRoomTitleGenerator 가 쓰인다. 두 구현의 조건이 서로 반대라 빈은 항상 하나만 생긴다.
 */
@Component
@ConditionalOnProperty(prefix = "app.chat.room-title", name = "llm-enabled", havingValue = "false")
public class FallbackChatRoomTitleGenerator implements ChatRoomTitleGenerator {

    @Override
    public String generate(String firstQuestion) {
        return ChatRoomTitles.fallback(firstQuestion);
    }
}
