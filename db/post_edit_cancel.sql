-- 공고 수정·취소(E2E-11). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 여러 번 실행해도 결과가 같다. 새 DB를 Hibernate가 만들면 이미 들어 있으므로 필요 없다(적용해도 무해).
-- 1) post.status ENUM → VARCHAR(20). 새 상태 CANCELED(작성자가 공고를 내림)를 넣는다.
--    ENUM 이면 상태를 더할 때마다 ALTER 가 필요해서 VARCHAR 로 바꾼다(엔티티에 @JdbcTypeCode(VARCHAR)). 기존 값은 그대로다.
-- 2) post.version: 공고 내용 버전(수정·취소마다 +1). 기존 공고는 0.

SET @is_enum := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'post' AND COLUMN_NAME = 'status' AND DATA_TYPE = 'enum');
SET @ddl := IF(@is_enum = 1, 'ALTER TABLE post MODIFY COLUMN status VARCHAR(20) NOT NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_version := (SELECT COUNT(*) FROM information_schema.COLUMNS
                     WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'post' AND COLUMN_NAME = 'version');
SET @ddl := IF(@has_version = 0, 'ALTER TABLE post ADD COLUMN version BIGINT NOT NULL DEFAULT 0', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SHOW COLUMNS FROM post LIKE 'status'; → varchar(20) / SHOW COLUMNS FROM post LIKE 'version'; → bigint, 기본 0
-- 되돌리기(이전 버전으로 돌아갈 때): version 열은 이전 앱이 쓰지 않으니 두어도 된다.
--   CANCELED 공고를 먼저 정리하고(참여·구독 행이 있으면 그 행부터) status 를 ENUM 으로 되돌린다:
--   DELETE FROM participation WHERE post_id IN (SELECT id FROM (SELECT id FROM post WHERE status='CANCELED') t);
--   DELETE FROM subscription WHERE post_id IN (SELECT id FROM (SELECT id FROM post WHERE status='CANCELED') t);
--   DELETE FROM post WHERE status = 'CANCELED';
--   ALTER TABLE post MODIFY COLUMN status ENUM('CLOSED','COMPLETED','OPEN') NOT NULL;
