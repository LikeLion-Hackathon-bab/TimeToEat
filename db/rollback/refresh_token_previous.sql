-- db/refresh_token_previous.sql 되돌리기(#591). 앱을 이전 버전으로 돌린 뒤에만 실행한다.
-- 새 버전 앱이 돌고 있을 때 실행하면 ddl-auto=validate 와 갱신 쿼리가 깨진다.
-- 여러 번 실행해도 결과가 같다.

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND INDEX_NAME = 'idx_refresh_token_previous');
SET @ddl := IF(@has_idx = 1, 'ALTER TABLE refresh_token DROP INDEX idx_refresh_token_previous', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'previous_valid_until');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE refresh_token DROP COLUMN previous_valid_until', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'previous_token');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE refresh_token DROP COLUMN previous_token', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
