-- ITV 모듈: 면접 세션, 질문, 답변 (REQ-ITV-01~08, REQ-LLM-06 / 기획서 8장 상태 머신 / ADR-012 비동기 작업 상태)

-- 면접에 쓴 공고는 삭제해도 목록에서만 숨긴다 (soft delete, Issue #9 결정). 면접 화면에서는 계속 보인다.
ALTER TABLE job_postings ADD COLUMN deleted_at TIMESTAMPTZ;

CREATE TABLE interviews (
    id                               BIGSERIAL    PRIMARY KEY,
    user_id                          BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    job_posting_id                   BIGINT       NOT NULL REFERENCES job_postings (id),
    resume_id                        BIGINT,                              -- 이력서(#14)에서 연결
    status                           VARCHAR(20)  NOT NULL CHECK (status IN
                                         ('READY', 'IN_PROGRESS', 'COMPLETED', 'ABANDONED', 'EXPIRED', 'FAILED', 'EVALUATED', 'EVAL_FAILED')),
    question_count                   INTEGER      NOT NULL CHECK (question_count > 0),
    question_generation_status       VARCHAR(20)  NOT NULL CHECK (question_generation_status IN ('PENDING', 'DONE', 'FAILED')),
    question_generation_requested_at TIMESTAMPTZ  NOT NULL,
    follow_up_status                 VARCHAR(20)  CHECK (follow_up_status IN ('PENDING')),
    follow_up_requested_at           TIMESTAMPTZ,
    position_seq                     INTEGER,
    position_follow_up               INTEGER,
    started_at                       TIMESTAMPTZ  NOT NULL,
    last_activity_at                 TIMESTAMPTZ  NOT NULL,
    ended_at                         TIMESTAMPTZ,
    version                          BIGINT       NOT NULL DEFAULT 0,
    CONSTRAINT ck_interviews_follow_up CHECK ((follow_up_status IS NULL) = (follow_up_requested_at IS NULL))
);

-- 진행 중 면접은 사용자당 1개 (REQ-ITV-01, 아키텍처 설계서 3.4절)
CREATE UNIQUE INDEX ux_interviews_one_in_progress ON interviews (user_id) WHERE status = 'IN_PROGRESS';
-- 하루 시작 상한(REQ-LLM-06)과 내 면접 목록
CREATE INDEX ix_interviews_user_started ON interviews (user_id, started_at DESC);
-- 오래 멈춘 작업 복구(ADR-012)와 만료(REQ-ITV-06)가 훑는 행
CREATE INDEX ix_interviews_generation_pending ON interviews (question_generation_requested_at) WHERE question_generation_status = 'PENDING';
CREATE INDEX ix_interviews_follow_up_pending ON interviews (follow_up_requested_at) WHERE follow_up_status = 'PENDING';
CREATE INDEX ix_interviews_in_progress_activity ON interviews (last_activity_at) WHERE status = 'IN_PROGRESS';
CREATE INDEX ix_interviews_job_posting ON interviews (job_posting_id);

CREATE TABLE questions (
    id              BIGSERIAL    PRIMARY KEY,
    interview_id    BIGINT       NOT NULL REFERENCES interviews (id) ON DELETE CASCADE,
    seq             INTEGER      NOT NULL CHECK (seq > 0),
    follow_up_index INTEGER      NOT NULL CHECK (follow_up_index >= 0),
    parent_id       BIGINT       REFERENCES questions (id) ON DELETE CASCADE,
    competency_id   BIGINT       REFERENCES competencies (id) ON DELETE SET NULL,
    competency_name VARCHAR(100) NOT NULL,
    text            TEXT         NOT NULL,
    source          VARCHAR(20)  NOT NULL CHECK (source IN ('JD', 'RESUME', 'GAP', 'WEAKNESS')),
    asked_at        TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_questions_position UNIQUE (interview_id, seq, follow_up_index),
    CONSTRAINT ck_questions_parent CHECK ((follow_up_index = 0) = (parent_id IS NULL))
);

CREATE TABLE answers (
    id              BIGSERIAL    PRIMARY KEY,
    interview_id    BIGINT       NOT NULL REFERENCES interviews (id) ON DELETE CASCADE,
    question_id     BIGINT       NOT NULL REFERENCES questions (id) ON DELETE CASCADE,
    text_masked     TEXT         NOT NULL,             -- 마스킹한 답변만 저장 (REQ-PII-07)
    skipped         BOOLEAN      NOT NULL,
    timed_out       BOOLEAN      NOT NULL,
    submitted_at    TIMESTAMPTZ  NOT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    -- 답변 중복 제출 방지 (REQ-ITV-05): 질문당 답변 1개, 같은 면접에서 같은 멱등 키는 1번
    CONSTRAINT uk_answers_question UNIQUE (question_id),
    CONSTRAINT uk_answers_idempotency UNIQUE (interview_id, idempotency_key)
);
