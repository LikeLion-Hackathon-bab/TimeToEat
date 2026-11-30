-- 모집 중 공고 목록(GET /api/v1/posts)과 1분마다 도는 만료 처리가 status, expired_at 으로 찾는다(#410).
-- 색인이 없어 공고 표 전체를 읽었다. 서버를 새 버전으로 띄우기 전이나 뒤 아무 때나 한 번 적용한다(색인은 validate 가 보지 않는다).
-- InnoDB 온라인 DDL 이라 쓰기를 막지 않는다. 여러 번 실행해도 된다(이미 있으면 건너뜀).
-- 되돌리기: ALTER TABLE post DROP INDEX idx_post_status_expired_at;
SET @has_idx := (SELECT COUNT(*) FROM information_schema.statistics
                 WHERE table_schema = DATABASE() AND table_name = 'post' AND index_name = 'idx_post_status_expired_at');
SET @ddl := IF(@has_idx = 0, 'ALTER TABLE post ADD INDEX idx_post_status_expired_at (status, expired_at)', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
