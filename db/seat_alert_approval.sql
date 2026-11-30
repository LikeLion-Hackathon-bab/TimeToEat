-- 빈자리 알림·승인제 참여(E2E-12). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- post_edit_cancel.sql(post.status VARCHAR) 뒤에 적용한다. 여러 번 실행해도 결과가 같다.
-- 새 DB를 Hibernate가 만들면 이미 들어 있으므로 필요 없다(적용해도 무해).
-- 1) post.approval_required: 승인제 공고 여부. 기존 공고는 0(바로 참여).
-- 2) subscription.notified_at: 마지막 빈자리 알림 시각(같은 공고는 한 사람에게 10분에 한 번).
-- 3) participation_request: 승인제 공고의 참가 신청(PENDING·APPROVED·REJECTED). 한 회원은 한 공고에 한 행.

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'post' AND COLUMN_NAME = 'approval_required');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE post ADD COLUMN approval_required BIT(1) NOT NULL DEFAULT b''0''', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has_col := (SELECT COUNT(*) FROM information_schema.COLUMNS
                 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'subscription' AND COLUMN_NAME = 'notified_at');
SET @ddl := IF(@has_col = 0, 'ALTER TABLE subscription ADD COLUMN notified_at DATETIME(6) NULL', 'DO 0');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

CREATE TABLE IF NOT EXISTS participation_request (
    id         BIGINT      NOT NULL AUTO_INCREMENT,
    post_id    BIGINT      NOT NULL,
    member_id  BIGINT      NOT NULL,
    status     VARCHAR(16) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    decided_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_participation_request_post_member UNIQUE (post_id, member_id),
    KEY idx_participation_request_post_status (post_id, status),
    KEY idx_participation_request_member (member_id),
    CONSTRAINT fk_participation_request_post FOREIGN KEY (post_id) REFERENCES post (id),
    CONSTRAINT fk_participation_request_member FOREIGN KEY (member_id) REFERENCES member (id)
) ENGINE = InnoDB DEFAULT CHARSET = utf8mb4;

-- 확인: SHOW COLUMNS FROM post LIKE 'approval_required'; SHOW COLUMNS FROM subscription LIKE 'notified_at';
--       SHOW CREATE TABLE participation_request;
-- 되돌리기(이전 버전으로 돌아갈 때): 이전 앱은 세 가지를 쓰지 않으므로 두어도 된다. 지우려면
--   DROP TABLE participation_request;
--   ALTER TABLE subscription DROP COLUMN notified_at;
--   ALTER TABLE post DROP COLUMN approval_required;
