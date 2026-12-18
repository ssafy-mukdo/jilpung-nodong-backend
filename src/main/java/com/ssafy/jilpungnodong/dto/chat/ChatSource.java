package com.ssafy.jilpungnodong.dto.chat;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.ssafy.jilpungnodong.dto.search.SourceItem;

/**
 * 답변의 출처 한 건. SSE done 이벤트와 chat_message.sources 가 같은 형식을 쓴다.
 * 없는 값도 필드를 빼지 않고 null 로 내보낸다.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ChatSource(String type, Long id, String title, String docNo, String answeredAt) {

    public static ChatSource from(SourceItem item) {
        return new ChatSource(item.type(), item.id(), item.title(), item.docNo(), item.answeredAt());
    }
}
