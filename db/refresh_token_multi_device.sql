-- 같은 계정으로 여러 기기에서 로그인할 수 있게 refresh_token 의 member_id 유니크를 일반 인덱스로 바꾼다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다. 여러 번 실행해도 결과가 같다(ddl-auto=validate 는 인덱스를 검사하지 않는다).
-- 새 버전은 로그인마다 행을 하나 만든다. 이 SQL 없이 띄우면 두 번째 기기 로그인이 유니크 위반(500)으로 실패한다.

-- 1) member_id 일반 인덱스(조회용)를 먼저 만든다
SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token' AND INDEX_NAME = 'idx_refresh_token_member');
SET @ddl := IF(@has_idx = 0, 'CREATE INDEX idx_refresh_token_member ON refresh_token (member_id)', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 2) Hibernate 가 만든 member_id 단독 유니크(이름이 UK… 로 환경마다 다름)를 찾아 지운다
SET @uk := (SELECT s.INDEX_NAME FROM information_schema.STATISTICS s
            WHERE s.TABLE_SCHEMA = DATABASE() AND s.TABLE_NAME = 'refresh_token' AND s.NON_UNIQUE = 0
              AND s.INDEX_NAME <> 'PRIMARY'
            GROUP BY s.INDEX_NAME
            HAVING COUNT(*) = 1 AND MAX(s.COLUMN_NAME) = 'member_id'
            LIMIT 1);
SET @ddl := IF(@uk IS NULL, 'DO 0', CONCAT('ALTER TABLE refresh_token DROP INDEX `', @uk, '`'));
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SHOW INDEX FROM refresh_token;  → member_id 는 idx_refresh_token_member(Non_unique=1)만, token 유니크는 그대로
-- 되돌리기(이전 버전으로 돌아갈 때): 회원마다 가장 최근 행만 남기고 지운 뒤 유니크를 다시 건다.
--   (자기 조인 DELETE는 작은 표에서 MySQL 실행 계획 때문에 0행을 지울 수 있어 파생 테이블로 고른다)
--   DELETE FROM refresh_token WHERE id IN (
--     SELECT id FROM (SELECT id, ROW_NUMBER() OVER (PARTITION BY member_id ORDER BY updated_at DESC, id DESC) AS rn
--                     FROM refresh_token) r WHERE r.rn > 1);
--   ALTER TABLE refresh_token ADD CONSTRAINT uk_refresh_token_member UNIQUE (member_id);
