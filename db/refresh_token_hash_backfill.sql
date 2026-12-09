-- refresh 토큰을 원문 대신 해시로 저장하기 2단계(#653). db/refresh_token_hash.sql 뒤에 실행한다.
-- 1단계 앱 배포가 끝난 뒤(이전 버전 서버가 모두 내려간 뒤)에 실행해야 한다.
--   이전 버전 서버는 원문만 바꾸고 해시는 그대로 둔다. 그 서버가 떠 있는 동안 원문을 지우면 해시가 옛 값인 행이 생긴다.
-- 하는 일
--   1) 원문이 있는 행의 해시를 원문에서 다시 구한다(빈 해시, 이전 서버가 남긴 옛 해시를 고친다).
--   2) 원문(token, previous_token)을 비운다. 그다음부터 DB 에는 해시와 암호문만 남는다.
-- 여러 번 실행해도 결과가 같다. 겹치기 배포 중 1단계 서버가 쓴 원문은 2단계 앱(RefreshRawTokenCleaner)이 10분 뒤부터 10분마다 지운다.
-- 해시 함수: MySQL SHA2(x, 256) 은 앱(Sha256.hex)과 같은 소문자 16진수 64자다.

SET @ready := (SELECT COUNT(*) FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'refresh_token'
                 AND COLUMN_NAME IN ('token_hash', 'previous_token_hash'));
-- 1단계 SQL 이 아직이면 아무것도 하지 않는다(열이 없으면 아래 UPDATE 가 실패하므로 PREPARE 로 감싼다).

SET @dml := IF(@ready = 2,
  'UPDATE refresh_token SET token_hash = SHA2(token, 256)
     WHERE token IS NOT NULL AND (token_hash IS NULL OR token_hash <> SHA2(token, 256))', 'DO 0');
PREPARE stmt FROM @dml; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @dml := IF(@ready = 2,
  'UPDATE refresh_token SET previous_token_hash = SHA2(previous_token, 256)
     WHERE previous_token IS NOT NULL AND (previous_token_hash IS NULL OR previous_token_hash <> SHA2(previous_token, 256))', 'DO 0');
PREPARE stmt FROM @dml; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @dml := IF(@ready = 2,
  'UPDATE refresh_token SET token = NULL, previous_token = NULL
     WHERE (token IS NOT NULL OR previous_token IS NOT NULL)
       AND (token IS NULL OR token_hash = SHA2(token, 256))
       AND (previous_token IS NULL OR previous_token_hash = SHA2(previous_token, 256))', 'DO 0');
PREPARE stmt FROM @dml; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SELECT COUNT(*) FROM refresh_token WHERE token IS NOT NULL OR previous_token IS NOT NULL;  → 0
--       SELECT COUNT(*) FROM refresh_token WHERE token_hash IS NULL;  → 0
-- 되돌리기: 원문은 되살릴 수 없다. 앱을 1단계 버전으로 돌리면 해시로 찾으므로 로그인은 그대로 이어진다.
--   해시 저장 이전 버전(1단계보다 앞)으로 돌릴 때만 db/rollback/refresh_token_hash.sql (원문 없는 행을 지움, 다시 로그인 필요).
