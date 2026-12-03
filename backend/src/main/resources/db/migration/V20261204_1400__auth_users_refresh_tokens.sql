-- AUTH 모듈: 사용자와 리프레시 토큰 (REQ-AUTH-01, 02, 04, 05 / ADR-003)

CREATE TABLE users (
    id            BIGSERIAL    PRIMARY KEY,
    email         VARCHAR(254) NOT NULL,           -- 소문자로 정규화한 값
    password_hash VARCHAR(100) NOT NULL,           -- BCrypt
    role          VARCHAR(20)  NOT NULL CHECK (role IN ('USER', 'ADMIN')),
    is_demo       BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at    TIMESTAMPTZ  NOT NULL,
    deleted_at    TIMESTAMPTZ,
    CONSTRAINT uk_users_email UNIQUE (email)
);

-- 원문은 쿠키로만 전달하고 여기에는 SHA-256 해시만 저장한다.
-- 같은 로그인에서 이어지는 토큰은 family_id를 공유한다 (재사용 탐지 시 계열 전체 폐기).
CREATE TABLE refresh_tokens (
    id          BIGSERIAL   PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    family_id   UUID        NOT NULL,
    token_hash  VARCHAR(64) NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL,
    expires_at  TIMESTAMPTZ NOT NULL,
    replaced_at TIMESTAMPTZ,
    revoked_at  TIMESTAMPTZ,
    CONSTRAINT uk_refresh_tokens_hash UNIQUE (token_hash)
);

CREATE INDEX ix_refresh_tokens_family ON refresh_tokens (family_id);
CREATE INDEX ix_refresh_tokens_user ON refresh_tokens (user_id);
