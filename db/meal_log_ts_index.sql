-- 식사 기록 시각 색인(개인 메뉴 추천). 서버를 새 버전으로 띄우기 전이나 뒤 아무 때나 한 번 적용한다(색인은 validate 가 보지 않는다).
-- 개인 추천 이유 "최근 2주 N명이 먹은 메뉴"(MealLogRepository.countEatersSince)는
--   where ts_utc >= ? and member_id <> ? and confidence >= 1 group by code
-- 로 센다. ts_utc 로 시작하는 색인이 없어 meal_log 를 전부 읽었다(30만 행 300~386ms). meal_log 는 지우지 않아 계속 쌓인다.
-- (ts_utc, confidence, code, member_id) 는 최근 2주 범위만 읽고, 쿼리에 쓰는 열이 모두 색인에 있어 표를 다시 읽지 않는다.
-- 이름·열은 엔티티(MealLog @Index idx_meal_ts_conf)와 같다.
-- InnoDB 온라인 DDL 이라 쓰기를 막지 않는다. 여러 번 실행해도 된다(이미 있으면 건너뜀).
-- 되돌리기: db/rollback/meal_log_ts_index.sql
SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'meal_log' AND index_name = 'idx_meal_ts_conf');
SET @ddl := IF(@has = 0, 'ALTER TABLE meal_log ADD INDEX idx_meal_ts_conf (ts_utc, confidence, code, member_id)', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
