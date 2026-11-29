-- 태그 수락·거절·해제(TimeToEat#350). article_tag 에 status, responded_at 열을 더한다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다. 여러 번 실행해도 결과가 같다.
-- 값: PENDING | ACCEPTED | DECLINED | REMOVED | WITHDRAWN. 값이 늘 수 있어 ENUM 대신 VARCHAR(엔티티는 @JdbcTypeCode VARCHAR).
-- 지금 있는 태그는 이미 확정된 것으로 보고 ACCEPTED 가 된다.
-- 기본값을 ACCEPTED 로 두는 이유: 앱을 이전 버전으로 되돌리면 이전 버전은 status 없이 넣는데, 그때도 예전처럼 바로 확정된다.
-- 새 버전은 새 태그에 PENDING 을 직접 넣는다.

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'article_tag' AND COLUMN_NAME = 'status');
SET @ddl := IF(@has_col = 0,
  'ALTER TABLE article_tag ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT ''ACCEPTED''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'article_tag' AND COLUMN_NAME = 'responded_at');
SET @ddl := IF(@has_col = 0,
  'ALTER TABLE article_tag ADD COLUMN responded_at DATETIME(6) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SELECT status, COUNT(*) FROM article_tag GROUP BY status;  → 처음에는 ACCEPTED 만
-- 되돌리기: 앱만 이전 버전으로 돌리면 된다(이전 버전은 이 열을 읽지 않고, 기본값 덕분에 넣기도 된다).
--   단, 되돌린 동안에는 대기·거절된 태그도 확정된 태그처럼 보인다. 열을 지우려면
--   ALTER TABLE article_tag DROP COLUMN responded_at, DROP COLUMN status;
