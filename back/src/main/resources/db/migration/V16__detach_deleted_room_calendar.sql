-- 방·참여·채팅 기록은 보관하고, 방 삭제 시 공통 캘린더는 연결을 끊은 뒤 영구 삭제한다.
ALTER TABLE scheduling_rooms MODIFY calendar_id BIGINT NULL;
ALTER TABLE scheduling_rooms
    ADD CONSTRAINT chk_active_room_calendar CHECK (deleted_at IS NOT NULL OR calendar_id IS NOT NULL);
