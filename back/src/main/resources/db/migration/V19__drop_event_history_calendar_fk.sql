-- event_histories.calendar_id → calendars FK가 있으면 지운다 (없으면 아무것도 하지 않는다)
-- V6는 이 FK를 만들지 않는다: 캘린더를 지워도 일정 이력(알림이 가리킨다)은 남긴다
-- 그런데 운영 DB에 이 FK가 있으면 이력이 있는 캘린더를 지울 때 1451에 걸려 캘린더 삭제·회원 탈퇴가 409로 막힌다
-- MySQL은 DROP FOREIGN KEY IF EXISTS가 없고 자동으로 붙은 FK 이름이 DB마다 다를 수 있어, 이름을 찾아 있을 때만 지운다
-- 같은 FK가 여러 개여도 하나라도 남으면 계속 막히므로 찾은 것을 한 번에 모두 지운다
SET @drop_list = (
    SELECT GROUP_CONCAT(DISTINCT CONCAT('DROP FOREIGN KEY `', constraint_name, '`'))
    FROM information_schema.key_column_usage
    WHERE table_schema = DATABASE()
      AND table_name = 'event_histories'
      AND column_name = 'calendar_id'
      AND referenced_table_name = 'calendars'
);
SET @drop_fk = IF(@drop_list IS NULL, 'DO 0', CONCAT('ALTER TABLE event_histories ', @drop_list));
PREPARE drop_fk FROM @drop_fk;
EXECUTE drop_fk;
DEALLOCATE PREPARE drop_fk;
