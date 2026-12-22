-- 관리자 답변 비교 이력 테이블을 추가한다. 다시 실행해도 안전하다.
BEGIN;

CREATE TABLE IF NOT EXISTS chat_evaluation (
    evaluation_id UUID PRIMARY KEY,
    member_id BIGINT NOT NULL REFERENCES member(member_id) ON DELETE CASCADE,
    question TEXT NOT NULL,
    baseline_result JSONB NOT NULL CHECK (jsonb_typeof(baseline_result) = 'object'),
    optimized_result JSONB NOT NULL CHECK (jsonb_typeof(optimized_result) = 'object'),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_chat_evaluation_member_created
    ON chat_evaluation (member_id, created_at DESC, evaluation_id DESC);

COMMIT;
