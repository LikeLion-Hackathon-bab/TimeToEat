-- meal_suggestion 에 후보를 만든 food-clip 버전(model_version)을 더한다. 버전별 채택률을 보려는 내부용 열이다(API 응답에는 없음).
-- meal_suggestion.sql, meal_suggestion_manual.sql 뒤에 한 번 적용한다(ddl-auto=validate). 서버 배포 전에 적용한다.
-- 여러 번 실행해도 된다(열이 있으면 건너뜀). 형식은 Hibernate 6(MySQL 8)이 MealSuggestion 엔티티에서 만드는 DDL과 같다.
-- 예전 food-ai 결과·직접 고른 글·이미 있는 행은 NULL 로 남는다.
-- 되돌리기: 이전 버전 서버는 이 열을 읽지 않으니 그대로 둬도 된다. 지우려면 ALTER TABLE meal_suggestion DROP COLUMN model_version;
SET @has_col := (SELECT COUNT(*) FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'meal_suggestion' AND column_name = 'model_version');
SET @ddl := IF(@has_col = 0,
               'ALTER TABLE meal_suggestion ADD COLUMN model_version VARCHAR(120) NULL',
               'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
