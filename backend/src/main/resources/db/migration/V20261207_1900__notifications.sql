-- 알림 (REQ-NTF-01, 02). 문구는 저장하지 않고 종류, 대상 번호, 수량만 둔다(읽을 때 문구를 만든다).
-- 회원 탈퇴로 사용자가 지워지면 함께 지운다.
CREATE TABLE notifications (
    id          BIGSERIAL PRIMARY KEY,
    user_id     BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    kind        VARCHAR(40) NOT NULL,
    resource_id BIGINT,
    amount      INTEGER,
    created_at  TIMESTAMPTZ NOT NULL,
    read_at     TIMESTAMPTZ
);

CREATE INDEX idx_notifications_user_created ON notifications (user_id, created_at DESC, id DESC);
CREATE INDEX idx_notifications_user_unread ON notifications (user_id) WHERE read_at IS NULL;
