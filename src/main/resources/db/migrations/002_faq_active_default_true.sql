-- faq.active를 "검수 통과분만 켬"에서 "기본 켜짐, 문제가 확인된 행만 끔"으로 바꾼다.
-- schema.sql은 CREATE TABLE IF NOT EXISTS라 이미 만든 DB에는 반영되지 않으므로 이 파일을 한 번 실행한다.
-- 끄는 11행의 이유는 docs/review/faq-review-2026-12-16.md의 보류 이유 묶음에 있다
-- (사업 종료·제도 변경, 사이트 경로 변경, 내용이 공식 출처와 다름).
BEGIN;

ALTER TABLE faq DROP CONSTRAINT IF EXISTS faq_active_check;
ALTER TABLE faq ALTER COLUMN active SET DEFAULT true;

UPDATE faq SET active = true WHERE NOT active;

UPDATE faq SET active = false
WHERE source_key IN (
    'C-255', 'C-1231', 'C-1155', 'C-259',
    'C-484', 'C-236', 'C-155',
    'C-459', 'C-504', 'C-367', 'C-55'
);

COMMIT;
