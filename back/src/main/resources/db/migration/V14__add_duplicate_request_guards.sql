-- 동시 요청·중복 요청 막기 (SCH PR10). 바뀌는 스키마를 한 파일에 모았다

-- 1. 조율방 초대: 같은 방·같은 회원의 대기 중 초대는 하나만 (캘린더 지정 초대 V7과 같은 방식)
-- 1-1. 이미 참여 중인 회원의 대기 초대는 수락으로 닫는다 (참여하면 대기 초대를 닫는 규칙에 맞춘다)
UPDATE room_invitations i
JOIN room_members m
  ON m.room_id = i.room_id
 AND m.user_id = i.invitee_id
 AND m.left_at IS NULL
SET i.status = 'ACCEPTED', i.responded_at = NOW(6), i.updated_at = NOW(6)
WHERE i.status = 'PENDING';

-- 1-2. 같은 방·같은 회원의 대기 초대가 여럿이면 가장 최근 것만 남기고 거절로 닫는다
UPDATE room_invitations i
JOIN room_invitations newer
  ON newer.room_id = i.room_id
 AND newer.invitee_id = i.invitee_id
 AND newer.status = 'PENDING'
 AND newer.id > i.id
SET i.status = 'DECLINED', i.responded_at = NOW(6), i.updated_at = NOW(6)
WHERE i.status = 'PENDING';

-- 1-3. 대기 중일 때만 1인 칸. 수락·거절된 초대는 NULL이라 몇 개든 남는다 (UNIQUE는 NULL끼리 겹쳐도 된다)
ALTER TABLE room_invitations
    ADD COLUMN pending_slot TINYINT GENERATED ALWAYS AS (
        CASE WHEN status = 'PENDING' THEN 1 ELSE NULL END
    ) STORED,
    ADD CONSTRAINT uk_room_invitations_pending UNIQUE (room_id, invitee_id, pending_slot);

-- 2. 멱등성 키: 같은 키로 다시 온 요청은 실행하지 않고 저장해 둔 응답을 돌려준다 (24시간 보관)
-- 성공한 요청만 남는다 (실패하면 업무 처리와 함께 롤백). 기록용이라 회원 FK는 두지 않는다
CREATE TABLE idempotency_keys (
    id            BIGINT       NOT NULL AUTO_INCREMENT,
    user_id       BIGINT       NOT NULL,
    idem_key      VARCHAR(100) NOT NULL,
    request_hash  VARCHAR(64)  NOT NULL,
    response_body TEXT         NULL,
    created_at    DATETIME(6)  NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_idempotency_keys_user_key UNIQUE (user_id, idem_key),
    INDEX idx_idempotency_keys_created_at (created_at)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4 COLLATE = utf8mb4_unicode_ci;

-- 3. 채팅: 클라이언트가 메시지마다 만든 id. 같은 사람이 같은 id로 다시 보내면 한 번만 저장된다
-- 이전 메시지는 NULL로 남는다
ALTER TABLE room_messages
    ADD COLUMN client_message_id VARCHAR(100) NULL,
    ADD CONSTRAINT uk_room_messages_member_client UNIQUE (member_id, client_message_id);

-- 4. Refresh Token 가족: 한 번의 로그인에서 이어지는 토큰들. 쓴 토큰은 지우지 않고 사용 시각을 남겨 재사용을 감지한다
ALTER TABLE refresh_tokens
    ADD COLUMN family_id VARCHAR(36) NULL,
    ADD COLUMN used_at DATETIME(6) NULL;
UPDATE refresh_tokens SET family_id = UUID() WHERE family_id IS NULL;
-- 기본값: 가족 id를 아직 넣지 않는 코드(배포 중 남은 옛 서버)가 저장해도 실패하지 않게 토큰마다 새 가족으로 둔다
ALTER TABLE refresh_tokens
    MODIFY family_id VARCHAR(36) NOT NULL DEFAULT (UUID()),
    ADD INDEX idx_refresh_tokens_family_id (family_id),
    ADD INDEX idx_refresh_tokens_expires_at (expires_at);
