package com.ssafy.jilpungnodong.exception;

/**
 * MCP 도구를 쓸 수 없어 답변의 근거 자료를 가져오지 못했음을 알린다. 도구 서버에 연결하지 못했을 때와 도구 호출이
 * 실패했을 때 모두 이 예외로 끝낸다. LLM 이 근거 없이 답변을 이어 가지 않게 하기 위함이다.
 */
public class McpToolUnavailableException extends RuntimeException {

    public McpToolUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
