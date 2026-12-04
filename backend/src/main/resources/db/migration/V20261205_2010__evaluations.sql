-- EVAL 모듈: 평가, 역량별 점수, 질문별 결과, 강점과 약점 (REQ-EVAL-01~05 / 기획서 8장 COMPLETED 이후 / ADR-012 비동기 채점)

CREATE TABLE evaluations (
    id           BIGSERIAL    PRIMARY KEY,
    interview_id BIGINT       NOT NULL REFERENCES interviews (id) ON DELETE CASCADE,
    user_id      BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    status       VARCHAR(20)  NOT NULL CHECK (status IN ('PENDING', 'EVALUATED', 'EVAL_FAILED')),
    requested_at TIMESTAMPTZ  NOT NULL,             -- 이번 채점을 요청한 시각 (오래 멈춘 작업 판단, 늦게 끝난 이전 작업 구별)
    evaluated_at TIMESTAMPTZ,
    retry_count  INTEGER      NOT NULL DEFAULT 0 CHECK (retry_count >= 0),  -- 재평가 횟수 (최대 2회, 애플리케이션 정책 값)
    total_score  NUMERIC(5, 2) CHECK (total_score BETWEEN 0 AND 100),
    grade        VARCHAR(1)   CHECK (grade IN ('S', 'A', 'B', 'C', 'D')),
    version      BIGINT       NOT NULL DEFAULT 0,
    created_at   TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_evaluations_interview UNIQUE (interview_id),
    CONSTRAINT ck_evaluations_result CHECK ((status = 'EVALUATED') = (total_score IS NOT NULL AND grade IS NOT NULL))
);

-- 오래 멈춘 채점 복구(ADR-012)가 PENDING만 훑는다
CREATE INDEX ix_evaluations_pending ON evaluations (requested_at) WHERE status = 'PENDING';

-- 역량별 점수: 그 역량 질문들의 1–5점 평균 (소수 둘째 자리)
CREATE TABLE competency_scores (
    id              BIGSERIAL    PRIMARY KEY,
    evaluation_id   BIGINT       NOT NULL REFERENCES evaluations (id) ON DELETE CASCADE,
    seq             INTEGER      NOT NULL,
    competency_id   BIGINT       REFERENCES competencies (id) ON DELETE SET NULL,
    competency_name VARCHAR(100) NOT NULL,
    weight          INTEGER      NOT NULL CHECK (weight BETWEEN 0 AND 100),
    score           NUMERIC(3, 2) NOT NULL CHECK (score BETWEEN 1 AND 5),
    question_count  INTEGER      NOT NULL CHECK (question_count > 0),
    CONSTRAINT uk_competency_scores_seq UNIQUE (evaluation_id, seq)
);

-- 본 질문별 결과. 꼬리 질문은 본 질문과 묶어 한 번 채점한다. 텍스트는 마스킹본만 저장한다 (REQ-PII-07)
CREATE TABLE evaluation_questions (
    id              BIGSERIAL    PRIMARY KEY,
    evaluation_id   BIGINT       NOT NULL REFERENCES evaluations (id) ON DELETE CASCADE,
    seq             INTEGER      NOT NULL,          -- 면접의 본 질문 번호
    question_id     BIGINT       REFERENCES questions (id) ON DELETE SET NULL,
    competency_name VARCHAR(100) NOT NULL,
    skipped         BOOLEAN      NOT NULL,
    score           INTEGER      NOT NULL CHECK (score BETWEEN 1 AND 5),   -- 건너뛴 질문은 1점
    rationale       TEXT         NOT NULL,
    feedback        TEXT         NOT NULL,
    improved_answer TEXT         NOT NULL,
    CONSTRAINT uk_evaluation_questions_seq UNIQUE (evaluation_id, seq)
);

-- 면접 전체의 강점과 약점 (각 최대 3개, 마스킹본)
CREATE TABLE evaluation_strengths (
    evaluation_id BIGINT  NOT NULL REFERENCES evaluations (id) ON DELETE CASCADE,
    seq           INTEGER NOT NULL,
    text          TEXT    NOT NULL,
    PRIMARY KEY (evaluation_id, seq)
);

CREATE TABLE evaluation_weaknesses (
    evaluation_id BIGINT  NOT NULL REFERENCES evaluations (id) ON DELETE CASCADE,
    seq           INTEGER NOT NULL,
    text          TEXT    NOT NULL,
    PRIMARY KEY (evaluation_id, seq)
);
