package com.ssafy.jilpungnodong.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "입력값이 올바르지 않습니다"),

    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "인증이 필요합니다"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "접근 권한이 없습니다"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "요청한 경로를 찾을 수 없습니다"),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "허용되지 않은 요청 방식입니다"),

    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "회원을 찾을 수 없습니다"),
    PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "비밀번호가 일치하지 않습니다"),
    EMAIL_DUPLICATED(HttpStatus.CONFLICT, "이미 가입된 이메일입니다"),
    CHAT_ROOM_FORBIDDEN(HttpStatus.FORBIDDEN, "채팅방 접근 권한이 없습니다"),
    CHAT_ROOM_NOT_FOUND(HttpStatus.NOT_FOUND, "채팅방을 찾을 수 없습니다"),
    EVALUATION_NOT_FOUND(HttpStatus.NOT_FOUND, "답변 비교 이력을 찾을 수 없습니다"),
    INVALID_REPLY_MESSAGE(HttpStatus.BAD_REQUEST, "답변 대상 질문이 올바르지 않습니다"),
    CHAT_MESSAGE_ALREADY_ANSWERED(HttpStatus.CONFLICT, "이미 답변이 등록된 질문입니다"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "이메일 또는 비밀번호를 확인해 주세요"),
    ACCESS_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Access Token이 만료되었습니다"),
    INVALID_REFRESH_TOKEN(HttpStatus.UNAUTHORIZED, "Refresh Token이 유효하지 않습니다"),

    AI_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "답변을 완료하지 못했습니다."),
    TOOL_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "상담 자료를 조회하지 못해 답변하지 못했습니다."),

    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "서버 오류가 발생했습니다");

    private final HttpStatus status;
    private final String message;
}
