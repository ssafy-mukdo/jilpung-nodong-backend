package com.ssafy.jilpungnodong.ingest;

/**
 * 적재 코드가 직접 던지는 예외. 메시지는 우리가 쓴 고정 문구(숫자, 설정 이름 정도)라서 로그에 그대로 남겨도 안전하다.
 *
 * SDK 나 JDBC 같은 외부 라이브러리 예외의 메시지에는 응답 본문이나 DB 행 내용이 섞일 수 있어
 * {@link IngestService#describe(Throwable)} 가 로그에서 뺀다. 그 메시지를 이 예외의 메시지에 옮겨 담지 말 것.
 */
class IngestFailedException extends IllegalStateException {

    IngestFailedException(String message) {
        super(message);
    }

    IngestFailedException(String message, Throwable cause) {
        super(message, cause);
    }
}
