-- 관리자 신고 처리(TimeToEat#334). report_block.sql 다음에 한 번 적용한다(ddl-auto=validate).
-- 여러 번 실행해도 같다(열이 이미 있으면 건너뜀). 되돌리기: 보통은 앱만 이전 버전으로(새 열·표는 둬도 이전 앱이 무시).

-- 관리자 조치 감사 기록. 추가만 하고 고치거나 지우지 않는다.
CREATE TABLE IF NOT EXISTS moderation_action (
    id BIGINT NOT NULL AUTO_INCREMENT,
    admin_id BIGINT NOT NULL,
    action VARCHAR(30) NOT NULL,                   -- REPORT_DISMISS, CONTENT_HIDE, CONTENT_RESTORE, MEMBER_SUSPEND, MEMBER_ACTIVATE
    target_type VARCHAR(20) NOT NULL,              -- MEMBER, ARTICLE, COMMENT, POST
    target_id BIGINT NOT NULL,
    report_id BIGINT NULL,
    before_state VARCHAR(30) NULL,
    after_state VARCHAR(30) NULL,
    reason VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_moderation_action_target (target_type, target_id),
    KEY idx_moderation_action_created (created_at)
);

-- 관리자가 숨긴 글·댓글. NULL = 보임.
SET @has := (SELECT COUNT(*) FROM information_schema.columns
             WHERE table_schema = DATABASE() AND table_name = 'article' AND column_name = 'hidden_at');
SET @sql := IF(@has = 0, 'ALTER TABLE article ADD COLUMN hidden_at DATETIME(6) NULL', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;

SET @has := (SELECT COUNT(*) FROM information_schema.columns
             WHERE table_schema = DATABASE() AND table_name = 'article_comment' AND column_name = 'hidden_at');
SET @sql := IF(@has = 0, 'ALTER TABLE article_comment ADD COLUMN hidden_at DATETIME(6) NULL', 'SELECT 1');
PREPARE s FROM @sql; EXECUTE s; DEALLOCATE PREPARE s;
