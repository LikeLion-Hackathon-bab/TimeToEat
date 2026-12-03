-- 글 식당의 카카오 장소 참조(TimeToEat #485). 카카오 운영정책상 로컬 API 결과(이름·주소·전화·분류·좌표)는 저장하지 않는다.
-- 새 앱은 place_id·restaurant_place_url 과 사용자가 친 검색어(restaurant_query)·사용자가 쓴 이름(restaurant_label)만 쓴다.
-- 열 추가만 한다. 옛 앱도 그대로 동작한다. 병합 전 선적용 가능. 여러 번 돌려도 같다.
-- 옛 글의 place_name·주소·좌표를 지우고 열을 없애는 일은 이 파일에서 하지 않는다(운영 데이터 삭제라 따로 확인 뒤 실행).
SET @has_query := (SELECT COUNT(*) FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'article' AND COLUMN_NAME = 'restaurant_query');
SET @ddl := IF(@has_query = 0,
  'ALTER TABLE article ADD COLUMN restaurant_query VARCHAR(100) NULL, ADD COLUMN restaurant_label VARCHAR(40) NULL',
  'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- 확인: SHOW COLUMNS FROM article LIKE 'restaurant_%';  → restaurant_query, restaurant_label 있음
-- 되돌리기: 앱만 이전 버전으로. 열은 남겨 둬도 된다.
