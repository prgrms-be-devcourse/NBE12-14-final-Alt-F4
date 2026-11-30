-- 초대 토큰 해시는 링크를 식별하며 조회 인덱스로도 사용한다
ALTER TABLE calendar_invitations
    ADD CONSTRAINT uk_calendar_invitations_token_hash UNIQUE (token_hash);
