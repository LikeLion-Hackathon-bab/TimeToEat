-- db/referral_identity_created_index.sql 되돌리기. 앱 버전과 상관없이 아무 때나 실행해도 된다(색인은 validate 가 보지 않는다).
-- 여러 번 실행해도 결과가 같다.
SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'referral_identity' AND index_name = 'idx_referral_identity_created');
SET @ddl := IF(@has > 0, 'ALTER TABLE referral_identity DROP INDEX idx_referral_identity_created', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
