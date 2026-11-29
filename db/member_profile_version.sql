-- member.profile_version: 내 정보(이름·소개·사진) 버전. 바뀌어 저장될 때마다 +1. 기존 회원은 0.
-- 두 기기에서 내 정보를 고칠 때, 화면이 읽은 번호와 다르면 저장하지 않고 409 를 준다(#349).
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate 라 열이 없으면 서버가 뜨지 않는다). 여러 번 실행해도 결과가 같다.

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'member' AND COLUMN_NAME = 'profile_version');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE member ADD COLUMN profile_version BIGINT NOT NULL DEFAULT 0', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SHOW COLUMNS FROM member LIKE 'profile_version';  → bigint, 기본 0
-- 되돌리기(이전 버전으로 돌아갈 때): 이전 앱은 이 열을 쓰지 않으니 두어도 된다. 지워야 하면
--   ALTER TABLE member DROP COLUMN profile_version;
