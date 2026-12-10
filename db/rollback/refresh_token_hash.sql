-- db/refresh_token_hash.sql 되돌리기(#653). 앱을 해시 저장 이전 버전으로 돌린 뒤에만 실행한다.
-- 새 버전 앱이 돌고 있을 때 실행하면 ddl-auto=validate 와 갱신 쿼리가 깨진다.
-- 여러 번 실행해도 결과가 같다.
-- 주의: 2단계(원문 지우기) 뒤라면 원문이 없는 행은 이전 버전이 찾을 수 없다. 그 행을 지운다.
--   그 기기들은 다시 로그인해야 한다. 1단계만 배포했다면 원문이 모두 있어 지워지는 행이 없다.

DELETE FROM refresh_token WHERE token IS NULL;

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND INDEX_NAME = 'uk_refresh_token_hash');
SET @ddl := IF(@has_idx > 0, 'ALTER TABLE refresh_token DROP INDEX uk_refresh_token_hash', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND INDEX_NAME = 'idx_refresh_token_previous_hash');
SET @ddl := IF(@has_idx > 0, 'ALTER TABLE refresh_token DROP INDEX idx_refresh_token_previous_hash', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'token_cipher');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE refresh_token DROP COLUMN token_cipher', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'previous_token_hash');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE refresh_token DROP COLUMN previous_token_hash', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'token_hash');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE refresh_token DROP COLUMN token_hash', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @nullable := (SELECT COUNT(*) FROM information_schema.COLUMNS
                  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'token'
                    AND IS_NULLABLE = 'YES');
SET @ddl := IF(@nullable = 1, 'ALTER TABLE refresh_token MODIFY COLUMN token VARCHAR(512) NOT NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
