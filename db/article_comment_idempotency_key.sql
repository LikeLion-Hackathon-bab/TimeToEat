-- 댓글 작성 요청의 Idempotency-Key. 같은 사람이 같은 키로 다시 보내면 댓글이 하나만 생긴다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 기존 댓글은 NULL 이고, NULL 은 유일 키에 걸리지 않는다.
-- 형식은 article_idempotency_key.sql 과 같다. 여러 번 실행해도 된다(이미 있으면 건너뜀).
-- 되돌리기: 앱만 이전 버전으로. 열과 유일 키는 둬도 이전 앱이 쓰지 않는다(NULL 로 들어감).
SET @has_col := (SELECT COUNT(*) FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'article_comment' AND column_name = 'idempotency_key');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE article_comment ADD COLUMN idempotency_key VARCHAR(64) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_uk := (SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'article_comment' AND index_name = 'uk_comment_author_idempotency_key');
SET @ddl := IF(@has_uk = 0,
               'ALTER TABLE article_comment ADD CONSTRAINT uk_comment_author_idempotency_key UNIQUE (author_id, idempotency_key)',
               'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
