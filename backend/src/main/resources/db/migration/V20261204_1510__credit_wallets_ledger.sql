-- CRD 모듈: 이용권 지갑과 원장 (REQ-CRD-01, 03, 04, 05 / ADR-006)
--
-- 원장은 추가 전용이다(수정, 삭제 금지). 잔액은 지갑에 함께 갱신하며 "잔액 = 원장 합계"가 항상 성립한다.
-- 차감, 환불, 지급은 지갑 행을 SELECT … FOR UPDATE로 잠근 트랜잭션에서 처리한다.

CREATE TABLE credit_wallets (
    user_id    BIGINT      PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    balance    INTEGER     NOT NULL CHECK (balance >= 0),
    updated_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE credit_ledger (
    id              BIGSERIAL   PRIMARY KEY,
    -- 회원 탈퇴 시 익명화(NULL)해 보관한다 (REQ-RET-02)
    user_id         BIGINT      REFERENCES users (id) ON DELETE SET NULL,
    type            VARCHAR(20) NOT NULL CHECK (type IN ('GRANT', 'PURCHASE', 'USE', 'REFUND')),
    -- 증감량. USE는 음수, 나머지는 양수
    amount          INTEGER     NOT NULL CHECK (amount <> 0),
    interview_id    BIGINT,
    -- 환불 사유 (REFUND만)
    reason          VARCHAR(40),
    -- 충전, 환불, 차감, 지급의 중복을 막는다 (예: interview-refund:42)
    idempotency_key VARCHAR(100) NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL,
    CONSTRAINT uk_credit_ledger_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT ck_credit_ledger_sign CHECK ((type = 'USE' AND amount < 0) OR (type <> 'USE' AND amount > 0))
);

CREATE INDEX ix_credit_ledger_user ON credit_ledger (user_id, created_at, id);

-- 이 마이그레이션 전에 가입한 사용자(데모 계정 포함)에게도 가입 지급을 기록한다 (REQ-AUTH-01).
-- 키가 같으므로 애플리케이션의 가입 지급과 겹쳐도 한 번만 남는다.
INSERT INTO credit_ledger (user_id, type, amount, idempotency_key, created_at)
SELECT id, 'GRANT', 3, 'signup-grant:' || id, now() FROM users;

INSERT INTO credit_wallets (user_id, balance, updated_at)
SELECT id, 3, now() FROM users;
