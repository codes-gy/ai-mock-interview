-- 운영자의 이용권 부여와 회수 (Issue #83, REQ-CRD-06, 07).
-- 원장은 추가 전용이다. 회수도 음수 기록(ADMIN_REVOKE)을 더하고 기존 기록은 고치지 않는다.
-- actor_id: 처리한 운영자의 사용자 번호. 외래 키를 두지 않아 운영자가 탈퇴해도 번호만 남는다(개인 식별 정보 없음).
-- note: 운영자가 남긴 사유(개인정보를 가린 값).
ALTER TABLE credit_ledger ADD COLUMN actor_id BIGINT;
ALTER TABLE credit_ledger ADD COLUMN note VARCHAR(200);

ALTER TABLE credit_ledger DROP CONSTRAINT credit_ledger_type_check;
ALTER TABLE credit_ledger ADD CONSTRAINT ck_credit_ledger_type
    CHECK (type IN ('GRANT', 'PURCHASE', 'USE', 'REFUND', 'ADMIN_GRANT', 'ADMIN_REVOKE'));

ALTER TABLE credit_ledger DROP CONSTRAINT ck_credit_ledger_sign;
ALTER TABLE credit_ledger ADD CONSTRAINT ck_credit_ledger_sign
    CHECK ((type IN ('USE', 'ADMIN_REVOKE') AND amount < 0) OR (type NOT IN ('USE', 'ADMIN_REVOKE') AND amount > 0));

-- 운영자 처리 기록은 처리한 운영자와 사유가 반드시 있다
ALTER TABLE credit_ledger ADD CONSTRAINT ck_credit_ledger_admin
    CHECK (type NOT IN ('ADMIN_GRANT', 'ADMIN_REVOKE') OR (actor_id IS NOT NULL AND note IS NOT NULL));

-- 운영 대시보드의 최근 처리 내역
CREATE INDEX ix_credit_ledger_admin ON credit_ledger (created_at DESC, id DESC) WHERE type IN ('ADMIN_GRANT', 'ADMIN_REVOKE');
