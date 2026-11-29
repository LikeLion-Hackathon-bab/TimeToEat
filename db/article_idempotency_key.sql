-- 글 작성 요청의 Idempotency-Key. 같은 글쓴이가 같은 키로 다시 보내면 글이 하나만 생긴다(#301).
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 기존 글은 NULL 이고, NULL 은 유일 키에 걸리지 않는다.
-- 형식은 Hibernate 6(MySQL 8)이 엔티티에서 만드는 DDL과 같다. 여러 번 실행해도 된다(이미 있으면 건너뜀).
SET @has_col := (SELECT COUNT(*) FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'article' AND column_name = 'idempotency_key');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE article ADD COLUMN idempotency_key VARCHAR(64) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_uk := (SELECT COUNT(*) FROM information_schema.statistics
                WHERE table_schema = DATABASE() AND table_name = 'article' AND index_name = 'uk_article_author_idempotency_key');
SET @ddl := IF(@has_uk = 0,
               'ALTER TABLE article ADD CONSTRAINT uk_article_author_idempotency_key UNIQUE (author_id, idempotency_key)',
               'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
