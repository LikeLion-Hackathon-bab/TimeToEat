-- 그룹 밥약 취소·참가 철회(TimeToEat #441). invitation_group.sql 다음에 한 번 적용한다(ddl-auto=validate).
-- confirmed_invitation_group_meeting 에 상태·취소 시각·취소한 사람·사유 열을 더한다. 기존 행은 CONFIRMED.
-- meeting_cancel.sql 과 같은 모양(VARCHAR 상태). 여러 번 실행해도 된다(열이 있으면 건너뜀).
SET @t := 'confirmed_invitation_group_meeting';
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'status') = 0,
               'ALTER TABLE confirmed_invitation_group_meeting ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT ''CONFIRMED''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancelled_at') = 0,
               'ALTER TABLE confirmed_invitation_group_meeting ADD COLUMN cancelled_at DATETIME(6) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancelled_by') = 0,
               'ALTER TABLE confirmed_invitation_group_meeting ADD COLUMN cancelled_by BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancel_reason') = 0,
               'ALTER TABLE confirmed_invitation_group_meeting ADD COLUMN cancel_reason VARCHAR(16) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SHOW COLUMNS FROM confirmed_invitation_group_meeting;
-- 되돌리기: 열을 두어도 이전 앱은 읽지 않는다. 지우려면 ALTER TABLE confirmed_invitation_group_meeting DROP COLUMN cancel_reason, DROP COLUMN cancelled_by, DROP COLUMN cancelled_at, DROP COLUMN status;
