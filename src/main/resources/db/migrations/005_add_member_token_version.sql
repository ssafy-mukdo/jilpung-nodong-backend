-- member에 token_version 열을 더한다.
-- schema.sql은 CREATE TABLE IF NOT EXISTS라 이미 만든 DB에는 반영되지 않으므로 이 파일을 한 번 실행한다.
-- 로그아웃하면 이 값을 올려, 그 전에 발급된 Access Token(ver claim)을 인증 단계에서 거절한다.
-- 기존 회원은 0으로 채워지고 ver claim이 없는 기존 토큰도 0으로 취급하므로 배포 직후 로그인이 끊기지 않는다.
-- 다시 실행해도 안전하다.
BEGIN;

ALTER TABLE member ADD COLUMN IF NOT EXISTS token_version INTEGER NOT NULL DEFAULT 0;

COMMIT;
