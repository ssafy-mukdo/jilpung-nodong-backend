package com.ssafy.jilpungnodong.dto.chat;

/** SSE delta 이벤트. 답변 텍스트 조각 하나이다. */
public record ChatStreamDelta(String text) {
}
