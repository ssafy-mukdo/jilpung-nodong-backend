# 공통 API 응답

이전 `eda-practice` 프로젝트의 응답 구조를 사용합니다.

## 성공

컨트롤러에서 `ApiResponse.ok(data)` 또는 `ApiResponse.ok(message, data)`를 반환합니다.
HTTP 상태는 `ResponseEntity`로 지정합니다.

```json
{"success":true,"message":"success","data":{"memberId":1}}
```

## 오류

업무 오류는 `throw new BusinessException(ErrorCode.FORBIDDEN)`처럼 발생시킵니다.
`GlobalExceptionHandler`가 상태 코드와 `ErrorResponse`로 변환합니다.

```json
{"success":false,"errorCode":"FORBIDDEN","message":"접근 권한이 없습니다","errors":null}
```

입력 검증 실패는 400이며 `errors`에 필드별 메시지를 담습니다.
잘못된 JSON·필수 요청 파라미터 누락·타입 오류도 400으로 처리합니다.
예상하지 못한 오류는 500으로 처리하며 내부 예외 내용은 응답에 포함하지 않습니다.
실패 응답은 `ErrorResponse`로 통일하므로 이전의 `ApiResponse.fail`은 가져오지 않습니다.

## 적용 범위

- `response`: `ApiResponse`, `ErrorResponse`
- `exception`: `ErrorCode`, `BaseException`, `BusinessException`, `GlobalExceptionHandler`
- 이전 명세의 오류 `{code,message}` 대신 위 구조를 사용합니다.
- 204 응답은 본문이 없습니다. SSE 이벤트는 이 JSON 응답으로 감싸지 않습니다.
- 인증 필터의 401·403 응답도 로그인 구현 시 같은 `ErrorResponse`로 연결합니다.
- 인증·회원별 세부 오류 코드는 해당 기능 구현 시 추가합니다.
