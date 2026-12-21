-- 채팅 요청별 지표 테이블 chat_metrics 를 만든다.
-- schema.sql은 CREATE TABLE IF NOT EXISTS라 이미 만든 DB에는 반영되지 않으므로 이 파일을 한 번 실행한다.
-- 번호 003 은 다른 변경(닉네임)이 쓰므로 비워 둔다. 다시 실행해도 안전하다.
BEGIN;

CREATE TABLE IF NOT EXISTS chat_metrics (
    request_id UUID PRIMARY KEY,
    user_message_id BIGINT REFERENCES chat_message(message_id) ON DELETE SET NULL,
    response_type VARCHAR(16) CHECK (response_type IN ('FAQ', 'LLM')),
    faq_similarity DOUBLE PRECISION,
    jev_result VARCHAR(16),
    llm_call_count INTEGER NOT NULL DEFAULT 0 CHECK (llm_call_count >= 0),
    input_tokens BIGINT,
    output_tokens BIGINT,
    embedding_tokens BIGINT,
    jev_metrics JSONB,
    model_usage JSONB,
    latency_ms BIGINT,
    status VARCHAR(16) NOT NULL CHECK (status IN ('RUNNING', 'SUCCESS', 'FAILED', 'CANCELLED')),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_chat_metrics_created
    ON chat_metrics (created_at DESC, request_id DESC);

COMMIT;
