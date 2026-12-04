-- ITV 모듈: 지운 면접의 시작 기록 (Issue #67, REQ-LLM-06, REQ-RET-03)
--
-- 하루 시작 상한은 interviews 행 수로 센다. 사용자가 면접 기록을 지워도 그날 시작한 횟수가 줄지 않도록,
-- 시스템 실패(FAILED)가 아닌 면접을 지울 때 사용자와 시작 시각만 남긴다(답변, 질문 같은 내용은 남기지 않는다).
-- 탈퇴하면 함께 지워진다.
CREATE TABLE deleted_interview_starts (
    id         BIGSERIAL   PRIMARY KEY,
    user_id    BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    started_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX ix_deleted_interview_starts_user ON deleted_interview_starts (user_id, started_at);
