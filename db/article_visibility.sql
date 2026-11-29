-- 글 공개 범위(TimeToEat#347). 여러 번 실행해도 같다(열이 이미 있으면 건너뜀).
-- FRIENDS = 친구 공개(기본, 지금까지의 모든 글), PRIVATE = 나만 보기. VARCHAR 라 값이 늘어도 ALTER 가 필요 없다.
-- 되돌리기: 보통은 앱만 이전 버전으로. 단, 이전 앱은 PRIVATE 글도 친구에게 보여 준다.
SET @has := (SELECT COUNT(*) FROM information_schema.columns
             WHERE table_schema = DATABASE() AND table_name = 'article' AND column_name = 'visibility');
SET @sql := IF(@has = 0, 'ALTER TABLE article ADD COLUMN visibility VARCHAR(16) NOT NULL DEFAULT ''FRIENDS''', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
