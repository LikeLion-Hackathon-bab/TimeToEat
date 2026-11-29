-- 친구 요청 알림 두 종류(#352): FRIEND_REQUEST_RECEIVED, FRIEND_REQUEST_ACCEPTED.
-- notification.type 이 아직 ENUM 이면 지금 값 목록 끝에 두 값을 더한다. 이미 VARCHAR 면(notification_type_varchar.sql 적용) 아무것도 안 한다.
-- 지금 목록을 information_schema 에서 읽어 그대로 두고 덧붙이므로, 다른 변경이 더한 값도 지우지 않는다. 여러 번 실행해도 된다.
-- 빠뜨리면 서버는 뜨지만(validate 는 ENUM 값을 보지 않는다) 친구 요청 알림 저장이 1265 오류로 버려진다.
SET @t := (SELECT column_type FROM information_schema.columns
           WHERE table_schema = DATABASE() AND table_name = 'notification' AND column_name = 'type');
SET @add := CONCAT(IF(INSTR(@t, '''FRIEND_REQUEST_RECEIVED''') = 0, ',''FRIEND_REQUEST_RECEIVED''', ''),
                   IF(INSTR(@t, '''FRIEND_REQUEST_ACCEPTED''') = 0, ',''FRIEND_REQUEST_ACCEPTED''', ''));
SET @ddl := IF(@t LIKE 'enum(%' AND @add <> '',
               CONCAT('ALTER TABLE notification MODIFY COLUMN type ', LEFT(@t, LENGTH(@t) - 1), @add, ') NOT NULL'),
               'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
