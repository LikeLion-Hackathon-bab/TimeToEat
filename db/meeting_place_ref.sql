-- 확정 밥약의 카카오 장소 참조(TimeToEat #484). 카카오 운영정책상 로컬 API 결과(이름·주소·좌표)는 저장하지 않는다.
-- 1) 다시 찾을 조건(장소 참조 JSON) 열 2개를 더한다. 2) 새 앱은 lat·lng·address 를 쓰지 않으므로 NULL 을 허용한다.
-- 옛 앱도 그대로 동작한다(열 추가·NULL 허용만). 병합 전 선적용 가능. 여러 번 돌려도 같다.
-- 옛 행의 좌표·주소를 지우고 열을 없애는 일은 이 파일에서 하지 않는다(운영 데이터 삭제라 따로 확인 뒤 실행).
SET @has_ref := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'meeting_place' AND COLUMN_NAME = 'location_ref');
SET @ddl := IF(@has_ref = 0,
  'ALTER TABLE meeting_place ADD COLUMN location_ref VARCHAR(2000) NULL, ADD COLUMN restaurant_ref VARCHAR(2000) NULL',
  'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @lat_not_null := (SELECT COUNT(*) FROM information_schema.COLUMNS
                      WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'meeting_place'
                        AND COLUMN_NAME = 'lat' AND IS_NULLABLE = 'NO');
SET @ddl := IF(@lat_not_null = 1,
  'ALTER TABLE meeting_place MODIFY lat DOUBLE NULL, MODIFY lng DOUBLE NULL',
  'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
-- 확인: SHOW COLUMNS FROM meeting_place;  → location_ref, restaurant_ref 있음, lat·lng Null=YES
-- 되돌리기: 앱만 이전 버전으로. 열은 남겨 둬도 된다.
