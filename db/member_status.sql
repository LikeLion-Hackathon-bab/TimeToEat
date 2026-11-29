-- 회원 상태(TimeToEat#322). 탈퇴·정지 회원을 토큰 필터에서 막기 위해 member.status 를 둔다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다. 여러 번 실행해도 결과가 같다.
-- 값: ACTIVE | SUSPENDED | WITHDRAWN. 값이 늘 수 있어 ENUM 대신 VARCHAR(엔티티는 @JdbcTypeCode VARCHAR).
-- 기존 회원은 모두 ACTIVE 가 된다.

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'member' AND COLUMN_NAME = 'status');
SET @ddl := IF(@has_col = 0,
  'ALTER TABLE member ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT ''ACTIVE''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'member' AND COLUMN_NAME = 'status_changed_at');
SET @ddl := IF(@has_col = 0,
  'ALTER TABLE member ADD COLUMN status_changed_at DATETIME(6) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SELECT status, COUNT(*) FROM member GROUP BY status;  → 처음에는 ACTIVE 만
-- 되돌리기: 앱만 이전 버전으로 돌리면 된다(이전 버전은 이 열을 읽지 않는다). 열을 지우려면
--   ALTER TABLE member DROP COLUMN status_changed_at, DROP COLUMN status;
