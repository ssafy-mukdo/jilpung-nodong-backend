package com.ssafy.jilpungnodong.dto.chat;

import java.util.List;

import com.ssafy.jilpungnodong.exception.ErrorCode;

/**
 * SSE error 이벤트. 스트림이 시작된 뒤의 오류는 HTTP 상태를 바꿀 수 없어 이벤트로 알린다.
 * actions 는 프런트가 이어서 안내할 동작이며, 안내할 것이 없으면 빈 배열이다.
 */
public record ChatStreamError(String errorCode, String message, List<ChatGuideAction> actions) {

    public static ChatStreamError of(ErrorCode errorCode) {
        return new ChatStreamError(errorCode.name(), errorCode.getMessage(), List.of());
    }

    public static ChatStreamError toolUnavailable() {
        return new ChatStreamError(
                ErrorCode.TOOL_UNAVAILABLE.name(),
                ErrorCode.TOOL_UNAVAILABLE.getMessage(),
                List.of(ChatGuideAction.CONNECT_COUNSELOR, ChatGuideAction.ASK_BOARD));
    }
}
