-- CRD 모듈: 모의 결제 충전 (REQ-CRD-02, Issue #13)
--
-- 결제 요청 한 건이 한 행이다. 사용자와 멱등 키(Idempotency-Key)마다 하나라서 같은 요청을 다시 보내도 결제와 충전은 한 번이다.
-- 승인되면 같은 트랜잭션에서 원장(credit_ledger)에 PURCHASE를 남긴다(원장 멱등 키 purchase:<id>).
-- 거절과 시간 초과는 원장 변화 없이 이 표에만 남는다. 시간 초과는 같은 키로 다시 결제할 수 있다.
CREATE TABLE credit_purchases (
    id                BIGSERIAL    PRIMARY KEY,
    -- 회원 탈퇴 시 익명화(NULL)해 보관한다 (REQ-RET-02, 원장과 같음)
    user_id           BIGINT       REFERENCES users (id) ON DELETE SET NULL,
    idempotency_key   VARCHAR(100) NOT NULL,
    bundle            INTEGER      NOT NULL CHECK (bundle > 0),
    status            VARCHAR(20)  NOT NULL CHECK (status IN ('PENDING', 'APPROVED', 'DECLINED', 'TIMED_OUT')),
    pg_transaction_id VARCHAR(100),
    balance_after     INTEGER,
    created_at        TIMESTAMPTZ  NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_credit_purchases_user_key UNIQUE (user_id, idempotency_key),
    CONSTRAINT ck_credit_purchases_approved CHECK (status <> 'APPROVED' OR (pg_transaction_id IS NOT NULL AND balance_after IS NOT NULL))
);
