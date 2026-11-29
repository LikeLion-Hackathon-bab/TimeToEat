-- 모든 기기 로그아웃(#351): member.session_version 열을 더한다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다. 여러 번 실행해도 결과가 같다.
-- 이 열이 없으면 ddl-auto=validate 에서 서버가 뜨지 않는다.
-- 기존 회원은 0. 이 기능 전에 나간 access 토큰(sv 클레임 없음)도 0 으로 보므로 배포 때 아무도 로그아웃되지 않는다.

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'member' AND COLUMN_NAME = 'session_version');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE member ADD COLUMN session_version INT NOT NULL DEFAULT 0', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SELECT COUNT(*) FROM member WHERE session_version IS NULL;  → 0
-- 되돌리기: 앱만 이전 버전으로 돌리면 된다(열이 남아 있어도 이전 버전은 읽지 않는다).
--   열까지 지울 때만: ALTER TABLE member DROP COLUMN session_version;
