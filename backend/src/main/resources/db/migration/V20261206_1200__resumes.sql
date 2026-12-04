-- RES 모듈: 이력서, 경험, 부족 역량 분석 (REQ-RES-01–04, Issue #14)
--
-- 원본 파일(PDF)과 원문 텍스트는 이 표에 저장하고(ADR-008) 보관 기한이 지나면 비운다(#17, purged_at).
-- 화면과 LLM에는 masked_text(개인정보를 가린 본문)만 쓴다(REQ-PII-07).
CREATE TABLE resumes (
    id                    BIGSERIAL    PRIMARY KEY,
    user_id               BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    title                 VARCHAR(100) NOT NULL,
    source_type           VARCHAR(10)  NOT NULL CHECK (source_type IN ('PDF', 'TEXT')),
    file_name             VARCHAR(255),
    original_file         BYTEA,
    original_text         TEXT,
    masked_text           TEXT         NOT NULL,
    analysis_status       VARCHAR(20)  NOT NULL CHECK (analysis_status IN ('PENDING', 'DONE', 'FAILED')),
    analysis_requested_at TIMESTAMPTZ  NOT NULL,
    analyzed_at           TIMESTAMPTZ,
    created_at            TIMESTAMPTZ  NOT NULL,
    purged_at             TIMESTAMPTZ
);

CREATE INDEX ix_resumes_user ON resumes (user_id, created_at DESC, id DESC);
CREATE INDEX ix_resumes_pending ON resumes (analysis_requested_at) WHERE analysis_status = 'PENDING';

-- 마스킹된 이력서에서 추출한 프로젝트와 경험 (REQ-RES-02)
CREATE TABLE resume_experiences (
    id          BIGSERIAL    PRIMARY KEY,
    resume_id   BIGINT       NOT NULL REFERENCES resumes (id) ON DELETE CASCADE,
    seq         INTEGER      NOT NULL,
    title       VARCHAR(200) NOT NULL,
    description TEXT         NOT NULL,
    CONSTRAINT uk_resume_experiences_seq UNIQUE (resume_id, seq)
);

-- 이력서와 공고 한 쌍의 부족 역량 분석 (REQ-RES-03)
CREATE TABLE resume_gap_analyses (
    id             BIGSERIAL   PRIMARY KEY,
    resume_id      BIGINT      NOT NULL REFERENCES resumes (id) ON DELETE CASCADE,
    job_posting_id BIGINT      NOT NULL REFERENCES job_postings (id) ON DELETE CASCADE,
    status         VARCHAR(20) NOT NULL CHECK (status IN ('PENDING', 'DONE', 'FAILED')),
    requested_at   TIMESTAMPTZ NOT NULL,
    analyzed_at    TIMESTAMPTZ,
    CONSTRAINT uk_resume_gap_analyses_pair UNIQUE (resume_id, job_posting_id)
);

CREATE INDEX ix_resume_gap_analyses_pending ON resume_gap_analyses (requested_at) WHERE status = 'PENDING';

-- 공고 역량마다 이력서 근거 유무 (근거가 없으면 부족 역량)
CREATE TABLE resume_competency_evidence (
    id              BIGSERIAL    PRIMARY KEY,
    gap_analysis_id BIGINT       NOT NULL REFERENCES resume_gap_analyses (id) ON DELETE CASCADE,
    seq             INTEGER      NOT NULL,
    competency_id   BIGINT       NOT NULL,
    competency_name VARCHAR(100) NOT NULL,
    has_evidence    BOOLEAN      NOT NULL,
    evidence        TEXT         NOT NULL,
    CONSTRAINT uk_resume_competency_evidence_seq UNIQUE (gap_analysis_id, seq)
);

-- 면접에 쓴 이력서 (#9에서 컬럼만 만들어 둠). 이력서를 지워도 면접 기록은 남긴다
ALTER TABLE interviews
    ADD CONSTRAINT fk_interviews_resume FOREIGN KEY (resume_id) REFERENCES resumes (id) ON DELETE SET NULL;
