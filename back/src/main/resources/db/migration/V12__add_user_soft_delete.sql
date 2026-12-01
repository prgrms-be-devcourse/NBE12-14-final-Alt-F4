-- 회원 탈퇴: 회원 줄은 남기고(다른 사람의 일정·채팅이 가리킨다) 탈퇴 시각만 기록한다
ALTER TABLE users ADD COLUMN deleted_at DATETIME(6) NULL;
