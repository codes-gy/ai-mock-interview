-- 프롬프트 인젝션 탐지 기록 (REQ-INJ-02). 무력화한 문장 하나마다 한 행.
-- 원문은 저장하지 않는다. 운영 대시보드(REQ-ADM-03)가 탐지 건수를 집계한다.
CREATE TABLE injection_events (
    id         BIGSERIAL   PRIMARY KEY,
    -- 시스템 작업이면 NULL. 회원 탈퇴 시 익명화(NULL)해 집계용으로 남긴다
    user_id    BIGINT      REFERENCES users (id) ON DELETE SET NULL,
    -- 데이터 영역 이름 (job_posting, resume, answer 등)
    source     VARCHAR(40) NOT NULL,
    -- 탐지 규칙 이름 (IGNORE_INSTRUCTIONS 등)
    pattern_id VARCHAR(40) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_injection_events_created_at ON injection_events (created_at);
