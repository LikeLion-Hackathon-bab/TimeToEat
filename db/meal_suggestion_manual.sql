-- meal_suggestion 에 인식 작업 상태(analysis_status)와 글쓴이 수정 횟수(revision)를 더한다(#353).
-- meal_suggestion.sql 뒤에 한 번 적용한다(ddl-auto=validate). 여러 번 실행해도 된다(열이 있으면 건너뜀).
-- 형식은 Hibernate 6(MySQL 8)이 MealSuggestion 엔티티에서 만드는 DDL과 같다.
-- analysis_status 는 PENDING | PROCESSING | SUCCEEDED | FAILED | SKIPPED. 값이 늘 때 ALTER 하지 않도록 VARCHAR.
-- 이미 있는 행은 인식이 끝난 뒤 만들어졌으니 SUCCEEDED, revision 은 0으로 채운다.
-- 되돌리기: 이전 버전 서버는 두 열을 읽지 않으니 그대로 둬도 된다.
--   지우려면 ALTER TABLE meal_suggestion DROP COLUMN analysis_status, DROP COLUMN revision;
SET @has_col := (SELECT COUNT(*) FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'meal_suggestion' AND column_name = 'analysis_status');
SET @ddl := IF(@has_col = 0,
               'ALTER TABLE meal_suggestion ADD COLUMN analysis_status VARCHAR(16) NOT NULL DEFAULT ''SUCCEEDED''',
               'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'meal_suggestion' AND column_name = 'revision');
SET @ddl := IF(@has_col = 0,
               'ALTER TABLE meal_suggestion ADD COLUMN revision INT NOT NULL DEFAULT 0',
               'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
