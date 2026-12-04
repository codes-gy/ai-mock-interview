-- JD 모듈: 공고와 추출된 역량 (REQ-JD-01, 02, 04 / ADR-012 비동기 분석 상태)

CREATE TABLE job_postings (
    id                    BIGSERIAL    PRIMARY KEY,
    user_id               BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    raw_text              TEXT         NOT NULL,             -- 앞뒤 공백을 뺀 본문 (50–10,000자, 애플리케이션에서 검증)
    job_role              VARCHAR(100),                      -- 사용자가 고른 직무 (선택)
    years_of_experience   INTEGER      CHECK (years_of_experience BETWEEN 0 AND 50),
    analysis_status       VARCHAR(20)  NOT NULL CHECK (analysis_status IN ('PENDING', 'DONE', 'FAILED')),
    analysis_requested_at TIMESTAMPTZ  NOT NULL,
    analyzed_at           TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL
);

CREATE INDEX ix_job_postings_user_created ON job_postings (user_id, created_at DESC);
-- 오래 멈춘 분석 복구(ADR-012)가 PENDING만 훑는다
CREATE INDEX ix_job_postings_pending ON job_postings (analysis_requested_at) WHERE analysis_status = 'PENDING';

CREATE TABLE competencies (
    id             BIGSERIAL    PRIMARY KEY,
    job_posting_id BIGINT       NOT NULL REFERENCES job_postings (id) ON DELETE CASCADE,
    seq            INTEGER      NOT NULL,
    name           VARCHAR(100) NOT NULL,
    description    TEXT         NOT NULL,
    weight         INTEGER      NOT NULL CHECK (weight BETWEEN 0 AND 100),
    CONSTRAINT uk_competencies_posting_seq UNIQUE (job_posting_id, seq)
);
