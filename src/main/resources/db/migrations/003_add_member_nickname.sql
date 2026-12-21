-- member에 nickname 열을 더한다.
-- schema.sql은 CREATE TABLE IF NOT EXISTS라 이미 만든 DB에는 반영되지 않으므로 이 파일을 한 번 실행한다.
-- 닉네임이 없던 기존 회원은 이메일 @ 앞부분(최대 20자)을 닉네임으로 채운다.
-- 앱 규칙이 2~20자라 한 글자면 뒤에 _ 를 붙인다. 다시 실행해도 안전하다.
BEGIN;

ALTER TABLE member ADD COLUMN IF NOT EXISTS nickname VARCHAR(20);

UPDATE member
SET nickname = left(rpad(split_part(email, '@', 1), greatest(char_length(split_part(email, '@', 1)), 2), '_'), 20)
WHERE nickname IS NULL;

ALTER TABLE member ALTER COLUMN nickname SET NOT NULL;

COMMIT;
