package com.ssafy.jilpungnodong.dto.chat;

import java.util.List;

/** SSE done 이벤트. 답변 저장이 커밋된 뒤에만 보낸다. sources 는 chat_message.sources 에 저장한 것과 같은 형식이다. */
public record ChatStreamDone(long assistantMessageId, String responseType, List<ChatSource> sources) {
}
