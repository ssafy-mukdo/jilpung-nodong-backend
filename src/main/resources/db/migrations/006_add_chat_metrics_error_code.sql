-- chat_metrics에 error_code 열을 더한다.
-- schema.sql은 CREATE TABLE IF NOT EXISTS라 이미 만든 DB에는 반영되지 않으므로 이 파일을 한 번 실행한다.
-- error 이벤트로 끝난 요청이 클라이언트에 보낸 ErrorCode 이름을 남겨, 도구 조회 실패(TOOL_UNAVAILABLE)와 그 밖의
-- 모델 실패(AI_UNAVAILABLE)를 구분한다. 성공, 취소, 연결 최대 유지 시간 초과로 닫힌 요청과 기존 행은 null이다.
-- 다시 실행해도 안전하다.
BEGIN;

ALTER TABLE chat_metrics ADD COLUMN IF NOT EXISTS error_code VARCHAR(32);

COMMIT;
