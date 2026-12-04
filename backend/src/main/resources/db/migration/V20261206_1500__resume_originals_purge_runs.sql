-- RET 모듈: 이력서 원본 분리와 파기 기록 (REQ-RET-01, 04, Issue #17)
--
-- 원본 파일(PDF)과 원문 텍스트를 resumes에서 별도 표로 옮긴다. 이력서 목록과 상세는 이 표를 읽지 않는다(#57 후속).
-- 업로드 후 30일이 지나면 이 표의 행을 지우고 resumes.purged_at을 남긴다. 마스킹본과 추출 결과(resumes, resume_experiences)는 유지한다.
CREATE TABLE resume_originals (
    resume_id     BIGINT      PRIMARY KEY REFERENCES resumes (id) ON DELETE CASCADE,
    original_file BYTEA,
    original_text TEXT,
    uploaded_at   TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_resume_originals_uploaded ON resume_originals (uploaded_at);

INSERT INTO resume_originals (resume_id, original_file, original_text, uploaded_at)
SELECT id, original_file, original_text, created_at FROM resumes
 WHERE purged_at IS NULL AND (original_file IS NOT NULL OR original_text IS NOT NULL);

ALTER TABLE resumes DROP COLUMN original_file, DROP COLUMN original_text;

-- 파기 작업 실행 기록 (REQ-RET-04, 운영 지표 REQ-ADM-03). 실행마다 한 행
CREATE TABLE purge_runs (
    id            BIGSERIAL   PRIMARY KEY,
    trigger       VARCHAR(20) NOT NULL CHECK (trigger IN ('SCHEDULED', 'MANUAL')),
    started_at    TIMESTAMPTZ NOT NULL,
    finished_at   TIMESTAMPTZ NOT NULL,
    target_count  INTEGER     NOT NULL CHECK (target_count >= 0),
    deleted_count INTEGER     NOT NULL CHECK (deleted_count >= 0)
);

CREATE INDEX ix_purge_runs_started ON purge_runs (started_at DESC);
