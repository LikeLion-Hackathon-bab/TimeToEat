-- refresh 회전 유예를 서버 메모리에서 DB 로 옮긴다(#591).
-- refresh_token 에 바로 앞 토큰과 그 토큰을 언제까지 받을지 두 열, 앞 토큰으로 찾는 색인을 더한다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다. 여러 번 실행해도 결과가 같다.
-- 두 열 모두 NULL 허용이라 이전 버전 앱이 돌고 있을 때 먼저 적용해도 된다(이전 버전은 이 열을 읽지 않는다).
-- 이 열이 없으면 새 버전은 ddl-auto=validate 에서 뜨지 않는다.
-- 토큰은 token 열과 같이 원문(JWT)으로 둔다. 원문 대신 해시로 바꾸려면 두 열을 함께 옮겨야 해서 따로 한다.

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'previous_token');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE refresh_token ADD COLUMN previous_token VARCHAR(512) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'previous_valid_until');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE refresh_token ADD COLUMN previous_valid_until DATETIME(6) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND INDEX_NAME = 'idx_refresh_token_previous');
SET @ddl := IF(@has_idx = 0, 'CREATE INDEX idx_refresh_token_previous ON refresh_token (previous_token)', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SHOW COLUMNS FROM refresh_token LIKE 'previous%';  → 두 줄, Null=YES
--       SHOW INDEX FROM refresh_token WHERE Key_name = 'idx_refresh_token_previous';  → 한 줄
-- 되돌리기: 앱만 이전 버전으로 돌리면 된다(열이 남아 있어도 이전 버전은 읽지 않는다). 그때부터 유예는 다시 메모리에만 있다.
--   열까지 지울 때만(이전 버전 앱으로 돌린 뒤):
--   ALTER TABLE refresh_token DROP INDEX idx_refresh_token_previous, DROP COLUMN previous_valid_until, DROP COLUMN previous_token;
