-- 초대 응답 마감과 보낸 사람 취소(#344). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 여러 번 실행해도 결과가 같다. 새 DB를 Hibernate가 만들면 1)·2)는 이미 들어 있다(적용해도 무해).
-- 1) invitation.status ENUM → VARCHAR(20). 새 상태 EXPIRED(응답 마감 지남)를 넣는다.
--    ENUM 이면 상태를 더할 때마다 ALTER 가 필요해서 VARCHAR 로 바꾼다(엔티티에 @JdbcTypeCode(VARCHAR)). 기존 값은 그대로다.
--    uk_invitation_pending_pair(식 인덱스)는 열 형식이 바뀌어도 그대로 남고 계속 동작한다(MySQL 8.0 에서 확인).
-- 2) invitation.expires_at: 응답 마감. 기존 초대는 만든 시각 + 24시간으로 채운다.
--    이미 마감이 지난 대기 중 초대는 서버가 뜬 뒤 1분 안에 EXPIRED 로 바뀐다(InvitationExpiryScheduler). 그 전에도 수락은 409.
-- 3) (status, expires_at) 인덱스: 1분마다 도는 만료 정리가 표 전체를 읽지 않게 한다.

SET @is_enum := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'invitation' AND COLUMN_NAME = 'status' AND DATA_TYPE = 'enum');
SET @ddl := IF(@is_enum = 1, 'ALTER TABLE invitation MODIFY COLUMN status VARCHAR(20) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'invitation' AND COLUMN_NAME = 'expires_at');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE invitation ADD COLUMN expires_at DATETIME(6) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

UPDATE invitation SET expires_at = COALESCE(created_at, NOW(6)) + INTERVAL 24 HOUR WHERE expires_at IS NULL;
-- 기본값: 이 열을 모르는 이전 버전 앱으로 되돌려도 초대 저장이 실패하지 않게 한다(새 앱은 늘 값을 넣는다).
--   기본값은 DB 세션 시간대로 계산된다. 앱은 한국 시각을 쓰므로 DB 가 UTC 면 되돌린 동안 만든 초대는 9시간 일찍 끝난다.
ALTER TABLE invitation MODIFY COLUMN expires_at DATETIME(6) NOT NULL DEFAULT (CURRENT_TIMESTAMP(6) + INTERVAL 24 HOUR);

SET @has_idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'invitation' AND INDEX_NAME = 'idx_invitation_status_expires');
SET @ddl := IF(@has_idx = 0, 'ALTER TABLE invitation ADD INDEX idx_invitation_status_expires (status, expires_at)', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SHOW COLUMNS FROM invitation LIKE 'status'; → varchar(20) / SHOW COLUMNS FROM invitation LIKE 'expires_at'; → datetime(6) NO, 기본값 식
-- 되돌리기(이전 버전으로 돌아갈 때): expires_at 열과 인덱스는 두어도 된다(이전 앱은 읽지 않고, 넣을 때는 기본값이 채운다).
--   EXPIRED 초대를 먼저 CANCELLED 로 바꾸고 status 를 ENUM 으로 되돌린다:
--   UPDATE invitation SET status = 'CANCELLED' WHERE status = 'EXPIRED';
--   ALTER TABLE invitation MODIFY COLUMN status ENUM('APPROVED','CANCELLED','PENDING','REJECTED') NULL;
