package com.ssafy.jilpungnodong.dto.chat;

import com.ssafy.jilpungnodong.exception.ErrorCode;

/** SSE error 이벤트. 스트림이 시작된 뒤의 오류는 HTTP 상태를 바꿀 수 없어 이벤트로 알린다. */
public record ChatStreamError(String errorCode, String message) {

    public static ChatStreamError of(ErrorCode errorCode) {
        return new ChatStreamError(errorCode.name(), errorCode.getMessage());
    }
}
