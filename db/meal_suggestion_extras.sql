-- meal_suggestion 에 같이 먹었을 수 있는 메뉴 후보(extra_candidates_json)를 더한다. 사진 인식 items 중 대표와 다른 코드, 최대 5개.
-- meal_suggestion_manual.sql 뒤에 한 번 적용한다(ddl-auto=validate). 여러 번 실행해도 된다(열이 있으면 건너뜀).
-- 형식은 Hibernate 6(MySQL 8)이 MealSuggestion 엔티티에서 만드는 DDL과 같다. 값은 [{"code","label","confidence","kind"}].
-- 기본값이 있는 열 추가라 서버 병합 전에 먼저 적용해도 된다. 이미 있는 행은 '[]'(후보 없음).
-- 되돌리기: 이전 버전 서버는 이 열을 읽지 않으니 그대로 둬도 된다.
--   지우려면 ALTER TABLE meal_suggestion DROP COLUMN extra_candidates_json;
SET @has_col := (SELECT COUNT(*) FROM information_schema.columns
                 WHERE table_schema = DATABASE() AND table_name = 'meal_suggestion' AND column_name = 'extra_candidates_json');
SET @ddl := IF(@has_col = 0,
               'ALTER TABLE meal_suggestion ADD COLUMN extra_candidates_json VARCHAR(1000) NOT NULL DEFAULT ''[]''',
               'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
