package com.ssafy.jilpungnodong.exception;

/**
 * MCP 검색 도구가 요청을 처리하지 못했음을 알린다. 메시지는 MCP 오류 결과로 모델에게 전달되므로
 * 내부 구현이나 비밀 값을 담지 않는다.
 */
public class SearchToolFailedException extends RuntimeException {

    public SearchToolFailedException(String message) {
        super(message);
    }
}
