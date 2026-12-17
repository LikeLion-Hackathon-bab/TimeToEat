-- db/meal_suggestion_extras.sql 되돌리기(#693). 앱을 이전 버전으로 돌린 뒤에만 실행한다.
-- 새 버전 앱이 돌고 있을 때 실행하면 ddl-auto=validate 가 깨진다. 이전 버전 앱은 이 열을 읽지 않으니 남겨 둬도 된다.
-- 여러 번 실행해도 결과가 같다.

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'meal_suggestion' AND COLUMN_NAME = 'extra_candidates_json');
SET @ddl := IF(@has_col = 1, 'ALTER TABLE meal_suggestion DROP COLUMN extra_candidates_json', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
