package com.ssafy.jilpungnodong.dto.chat;

/** SSE meta 이벤트. 스트림의 첫 이벤트이며 접수된 질문을 알려 준다. */
public record ChatStreamMeta(String requestId, long roomId, long userMessageId) {
}
