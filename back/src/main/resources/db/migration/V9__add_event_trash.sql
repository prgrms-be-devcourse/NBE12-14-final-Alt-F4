-- 일정 휴지통: 삭제한 시각과 사람. NULL이면 휴지통에 없는 일정
ALTER TABLE events ADD COLUMN deleted_at DATETIME(6) NULL;
ALTER TABLE events ADD COLUMN deleted_by BIGINT NULL;
-- 캘린더별 휴지통 목록
CREATE INDEX idx_events_calendar_deleted ON events (calendar_id, deleted_at);
-- 자동 삭제 대상 고르기
CREATE INDEX idx_events_deleted ON events (deleted_at);

-- 회차 휴지통: "이 일정만" 삭제한 회차(DELETED)의 삭제 시각과 사람. 기존 DELETED 줄은 NULL이라 휴지통에 안 보인다
ALTER TABLE event_exceptions ADD COLUMN deleted_at DATETIME(6) NULL;
ALTER TABLE event_exceptions ADD COLUMN deleted_by BIGINT NULL;
CREATE INDEX idx_event_exceptions_deleted ON event_exceptions (deleted_at);
