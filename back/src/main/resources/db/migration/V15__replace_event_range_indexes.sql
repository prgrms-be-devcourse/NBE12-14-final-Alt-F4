-- 기간 조회(캘린더 id IN + 휴지통 아님 + 시작 시각 범위)를 한 인덱스로 찾는다
-- (calendar_id, deleted_at)만 있으면 MySQL이 idx_events_deleted(deleted_at IS NULL)를 골라 지운 적 없는 일정을 모두 읽는다
CREATE INDEX idx_events_calendar_deleted_start ON events (calendar_id, deleted_at, start_at);

-- 새 인덱스의 앞 칸과 같아 필요 없다 (캘린더 휴지통 목록도 새 인덱스를 쓴다)
DROP INDEX idx_events_calendar_deleted ON events;
-- 남겨 두면 기간 조회가 계속 이 인덱스를 고른다. 자동 삭제 조회(deleted_at < cutoff)는 새 인덱스의 skip scan으로 찾는다
-- calendar_id FK는 V1의 FK 인덱스가 따로 있어 지워도 된다
DROP INDEX idx_events_deleted ON events;
