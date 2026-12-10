-- refresh 토큰을 원문 대신 해시로 저장하기 1단계(#653).
-- 열 세 개와 색인 두 개를 더하고, token 열을 NULL 허용으로 바꾼다. 데이터는 바꾸지 않는다.
--   token_hash          지금 토큰의 SHA-256(소문자 16진수 64자, MySQL SHA2(x, 256) 과 같은 값). 유일 키.
--   previous_token_hash 바로 앞 토큰의 SHA-256.
--   token_cipher        지금 토큰을 서버 키로 암호화한 값. 유예 중 앞 토큰으로 온 갱신에 지금 토큰을 다시 줄 때 쓴다.
-- 여러 번 실행해도 결과가 같다. 모두 NULL 허용이라 이전 버전 앱이 돌고 있을 때 먼저 적용해도 된다
-- (이전 버전은 새 열을 읽지 않고, token 은 늘 채워 쓴다).
-- 이 열이 없으면 새 버전은 ddl-auto=validate 에서 뜨지 않는다.
-- 해시 채우기와 원문 지우기는 2단계 SQL(refresh_token_hash_backfill.sql)이 한다.

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'token_hash');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE refresh_token ADD COLUMN token_hash VARCHAR(64) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'previous_token_hash');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE refresh_token ADD COLUMN previous_token_hash VARCHAR(64) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'token_cipher');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE refresh_token ADD COLUMN token_cipher VARCHAR(1024) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND INDEX_NAME = 'uk_refresh_token_hash');
SET @ddl := IF(@has_idx = 0, 'CREATE UNIQUE INDEX uk_refresh_token_hash ON refresh_token (token_hash)', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND INDEX_NAME = 'idx_refresh_token_previous_hash');
SET @ddl := IF(@has_idx = 0, 'CREATE INDEX idx_refresh_token_previous_hash ON refresh_token (previous_token_hash)', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2단계에서 원문을 비우려면 token 이 NULL 을 받아야 한다. 이미 NULL 허용이면 건너뛴다.
-- 유일 키는 그대로 둔다(MySQL 유일 키는 NULL 여러 개를 허용한다).
SET @not_null := (SELECT COUNT(*) FROM information_schema.COLUMNS
                  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND COLUMN_NAME = 'token'
                    AND IS_NULLABLE = 'NO');
SET @ddl := IF(@not_null = 1, 'ALTER TABLE refresh_token MODIFY COLUMN token VARCHAR(512) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SHOW COLUMNS FROM refresh_token WHERE Field IN ('token', 'token_hash', 'previous_token_hash', 'token_cipher');
--         → 네 줄 모두 Null=YES
--       SHOW INDEX FROM refresh_token WHERE Key_name IN ('uk_refresh_token_hash', 'idx_refresh_token_previous_hash');
--         → 두 줄, uk_refresh_token_hash 는 Non_unique=0
-- 되돌리기: 앱만 이전 버전으로 돌리면 된다(이전 버전은 새 열을 읽지 않는다).
--   열까지 지울 때만 db/rollback/refresh_token_hash.sql (앱을 이전 버전으로 돌린 뒤).
