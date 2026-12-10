-- db/meal_log_ts_index.sql 되돌리기. 앱 버전과 상관없이 아무 때나 실행해도 된다(색인은 validate 가 보지 않는다).
-- 지우면 개인 추천 집계가 다시 meal_log 전체를 읽는다. 여러 번 실행해도 결과가 같다.
SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'meal_log' AND index_name = 'idx_meal_ts_conf');
SET @ddl := IF(@has > 0, 'ALTER TABLE meal_log DROP INDEX idx_meal_ts_conf', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
