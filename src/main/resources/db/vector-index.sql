-- 벡터 검색 인덱스. db/vector-schema.sql 실행 후, CSV 적재가 끝난 뒤에 실행한다.
--
-- 적재 전에 만들지 않는 이유: 행을 넣을 때마다 인덱스가 갱신되어 느려지고, 데이터가 쌓인 뒤 만든 인덱스가 품질이 더 좋다.
-- faq는 400여 건이라 인덱스 없이 전체 비교(정확 검색)를 해도 충분하므로 만들지 않는다.
--
-- hnsw: 근사 최근접 검색 인덱스. vector_cosine_ops는 코사인 거리(<=>) 검색에 쓰는 연산자 클래스다.
-- 쿼리의 ORDER BY가 `embedding <=> ...`일 때만 이 인덱스를 탄다.

CREATE INDEX IF NOT EXISTS consultation_case_embedding_hnsw_idx
    ON consultation_case USING hnsw (embedding vector_cosine_ops);
