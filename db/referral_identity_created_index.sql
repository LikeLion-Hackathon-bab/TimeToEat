-- 추천 코드 카카오 계정 기록(referral_identity) 정리용 색인. 서버를 새 버전으로 띄우기 전이나 뒤 아무 때나 한 번 적용한다
-- (색인은 validate 가 보지 않는다).
-- 1년 지난 행을 DELETE FROM referral_identity WHERE created_at < ? 로 지운다. created_at 색인이 없어 표 전체를 훑었고,
-- REPEATABLE READ 에서 훑은 모든 행과 틈을 잠가, 그동안 추천 코드 등록(INSERT IGNORE)이 기다렸다.
-- 색인이 있으면 1년 지난 범위만 읽고 잠근다. 이름·열은 엔티티(ReferralIdentity @Index idx_referral_identity_created)와 같다.
-- InnoDB 온라인 DDL 이라 쓰기를 막지 않는다. 여러 번 실행해도 된다(이미 있으면 건너뜀).
-- 되돌리기: db/rollback/referral_identity_created_index.sql
SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'referral_identity' AND index_name = 'idx_referral_identity_created');
SET @ddl := IF(@has = 0, 'ALTER TABLE referral_identity ADD INDEX idx_referral_identity_created (created_at)', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
