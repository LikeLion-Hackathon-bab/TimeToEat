-- article.version: @Version 낙관적 잠금 열. 예전 Hibernate ddl-auto 가 NULL 허용으로 만들었다.
-- Hibernate 7(Boot 4)은 @Version 열을 NOT NULL 로 보고, NULL 인 글은 수정 때 잠금 비교가 어긋난다.
-- 1) NULL 을 0 으로 채우고 2) NOT NULL 기본 0 으로 바꾼다. 이미 NOT NULL 이면 아무것도 안 한다.
SET @nullable := (SELECT COUNT(*) FROM information_schema.COLUMNS
                  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'article' AND COLUMN_NAME = 'version'
                    AND IS_NULLABLE = 'YES');
SET @dml := IF(@nullable = 1, 'UPDATE article SET version = 0 WHERE version IS NULL', 'DO 0');
PREPARE stmt FROM @dml; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @ddl := IF(@nullable = 1, 'ALTER TABLE article MODIFY COLUMN version BIGINT NOT NULL DEFAULT 0', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 확인: SHOW COLUMNS FROM article LIKE 'version';  → bigint, NO, 기본 0
-- 되돌리기: 필요 없다(예전 앱도 NOT NULL 열을 그대로 쓴다).
