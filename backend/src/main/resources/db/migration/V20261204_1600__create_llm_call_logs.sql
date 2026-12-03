-- LLM 호출 기록 (REQ-LLM-05). 공급자를 한 번 부를 때마다 한 행.
-- 프롬프트·응답 본문은 저장하지 않는다 (REQ-PII-07). 운영 대시보드(ADM)가 집계한다.
CREATE TABLE llm_call_logs (
    id             BIGSERIAL    PRIMARY KEY,
    task           VARCHAR(40)  NOT NULL,
    prompt_version VARCHAR(40)  NOT NULL,
    provider       VARCHAR(20)  NOT NULL,
    model          VARCHAR(100),
    input_tokens   INTEGER      NOT NULL CHECK (input_tokens >= 0),
    output_tokens  INTEGER      NOT NULL CHECK (output_tokens >= 0),
    latency_ms     BIGINT       NOT NULL CHECK (latency_ms >= 0),
    success        BOOLEAN      NOT NULL,
    error_type     VARCHAR(40),
    created_at     TIMESTAMPTZ  NOT NULL,
    CONSTRAINT llm_call_logs_error_type_chk CHECK (success = (error_type IS NULL))
);

CREATE INDEX llm_call_logs_created_at_idx ON llm_call_logs (created_at);
CREATE INDEX llm_call_logs_task_created_at_idx ON llm_call_logs (task, created_at);
