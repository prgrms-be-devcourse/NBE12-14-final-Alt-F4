-- 조율 범위 끝 날짜를 비워 둘 수 있게 한다 (null = 끝 없음)
ALTER TABLE scheduling_rooms MODIFY COLUMN end_date DATE NULL;
