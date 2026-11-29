-- 확정된 밥약 취소·참가 철회(TimeToEat #331). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- confirmed_meeting, confirmed_invitation_meeting 에 상태·취소 시각·취소한 사람·사유 열을 더한다. 기존 행은 CONFIRMED.
-- 상태·사유는 ENUM이 아니라 VARCHAR라 값이 늘어도 ALTER가 필요 없다. 형식은 Hibernate 6(MySQL 8)이 엔티티에서 만드는 DDL과 같다.
-- 여러 번 실행해도 된다(열이 있으면 건너뜀).
SET @t := 'confirmed_meeting';
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'status') = 0,
               'ALTER TABLE confirmed_meeting ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT ''CONFIRMED''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancelled_at') = 0,
               'ALTER TABLE confirmed_meeting ADD COLUMN cancelled_at DATETIME(6) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancelled_by') = 0,
               'ALTER TABLE confirmed_meeting ADD COLUMN cancelled_by BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancel_reason') = 0,
               'ALTER TABLE confirmed_meeting ADD COLUMN cancel_reason VARCHAR(16) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @t := 'confirmed_invitation_meeting';
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'status') = 0,
               'ALTER TABLE confirmed_invitation_meeting ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT ''CONFIRMED''', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancelled_at') = 0,
               'ALTER TABLE confirmed_invitation_meeting ADD COLUMN cancelled_at DATETIME(6) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancelled_by') = 0,
               'ALTER TABLE confirmed_invitation_meeting ADD COLUMN cancelled_by BIGINT NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF((SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = @t AND column_name = 'cancel_reason') = 0,
               'ALTER TABLE confirmed_invitation_meeting ADD COLUMN cancel_reason VARCHAR(16) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
