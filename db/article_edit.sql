-- 식사 인증 글을 마지막으로 고친 시각(#423). 고친 적 없는 글은 NULL. 화면이 "수정됨"을 보일 때 쓴다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 형식은 Hibernate 6(MySQL 8)이 엔티티에서 만드는 DDL과 같다.
-- 여러 번 실행해도 된다(열이 있으면 건너뜀). 기본값이 NULL 인 열 추가라 병합 전에 먼저 적용해도 된다.
-- 되돌리기: 이전 버전 서버는 이 열을 읽지 않으니 그대로 둬도 된다. 지우려면 ALTER TABLE article DROP COLUMN edited_at;
SET @has_col := (SELECT COUNT(*) FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'article' AND column_name = 'edited_at');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE article ADD COLUMN edited_at DATETIME(6) NULL', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
