-- SHR 모듈: 리포트 공유 링크 (REQ-SHR-01~04). 토큰 원문은 저장하지 않고 SHA-256 해시만 둔다

CREATE TABLE share_links (
    id             BIGSERIAL    PRIMARY KEY,
    -- 면접이나 회원을 지우면 링크도 함께 지워져 더 열리지 않는다
    interview_id   BIGINT       NOT NULL REFERENCES interviews (id) ON DELETE CASCADE,
    user_id        BIGINT       NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    token_hash     VARCHAR(64)  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    expires_at     TIMESTAMPTZ  NOT NULL,
    revoked_at     TIMESTAMPTZ,
    view_count     INTEGER      NOT NULL DEFAULT 0 CHECK (view_count >= 0),
    last_viewed_at TIMESTAMPTZ,
    CONSTRAINT uk_share_links_token UNIQUE (token_hash),
    CONSTRAINT ck_share_links_period CHECK (expires_at > created_at)
);

CREATE INDEX ix_share_links_interview ON share_links (interview_id, created_at DESC);
