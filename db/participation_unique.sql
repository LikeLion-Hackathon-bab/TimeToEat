-- 같은 회원이 같은 공고에 두 번 참여한 행을 DB가 막는다(uk_participation_post_member).
-- 앱은 공고 행 잠금(SELECT ... FOR UPDATE) 뒤 중복을 확인한다. 이 제약은 잠금이 빠지거나 시드·수동 SQL 로 들어오는 중복을 막는 마지막 방어다.
-- 새 DB를 Hibernate가 만들면 이미 들어 있다. 기존 DB에만 적용한다. 여러 번 실행해도 된다.
--
-- 적용 전 확인(db/unique_guards_check.sql). 행이 나오면 아래 1) 이 같은 (공고, 회원) 중 가장 먼저 들어온 행만 남긴다:
--   SELECT post_id, member_id, COUNT(*) FROM participation GROUP BY post_id, member_id HAVING COUNT(*) > 1;

-- 1) 중복 정리: 같은 (post_id, member_id) 중 id 가 가장 작은 행만 남긴다. 중복이 없으면 아무 일도 없다.
--    남길 id 를 GROUP BY 로 먼저 고른다. 자기 조인 DELETE 는 post_id·member_id 에 인덱스가 따로 있는 표에서
--    MySQL 8.0 최적화기가 0행을 고르는 일이 있어(2) 에서 1062 로 멈춤) 쓰지 않는다.
--    안쪽을 파생 테이블로 한 번 더 감싸야 같은 표를 고치면서 읽는 1093 오류가 나지 않는다.
DELETE FROM participation
WHERE id NOT IN (SELECT keep_id FROM (SELECT MIN(id) AS keep_id FROM participation GROUP BY post_id, member_id) k);

-- 2) 유일 제약(이미 있으면 건너뜀)
SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'participation' AND index_name = 'uk_participation_post_member');
SET @ddl := IF(@has = 0, 'ALTER TABLE participation ADD CONSTRAINT uk_participation_post_member UNIQUE (post_id, member_id)', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
