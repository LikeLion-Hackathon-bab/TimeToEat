-- 신고·차단(TimeToEat#325). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 상태·종류 열은 VARCHAR다(MySQL ENUM은 값을 더할 때마다 ALTER가 필요했다). 엔티티는 @JdbcTypeCode(VARCHAR).
-- 새 표만 만들고 기존 데이터는 건드리지 않는다. 되돌리기: 두 표를 DROP(데이터 삭제), 보통은 앱만 이전 버전으로.

-- 차단: blocker 가 blocked 를 차단. 한 쌍에 한 행. 효과는 양쪽 모두(친구 목록·피드·댓글에서 서로 빠짐).
CREATE TABLE IF NOT EXISTS member_block (
    blocker_id BIGINT NOT NULL,
    blocked_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (blocker_id, blocked_id),
    KEY idx_member_block_blocked (blocked_id),
    CONSTRAINT fk_member_block_blocker FOREIGN KEY (blocker_id) REFERENCES member (id) ON DELETE CASCADE,
    CONSTRAINT fk_member_block_blocked FOREIGN KEY (blocked_id) REFERENCES member (id) ON DELETE CASCADE
);

-- 신고: 한 회원이 같은 대상을 한 번만. 신고만으로 대상에게 조치하지 않는다(관리자가 처리).
-- 대상 글·댓글이 지워져도 신고 기록은 남긴다(target_id 에 외래 키 없음).
CREATE TABLE IF NOT EXISTS report (
    id BIGINT NOT NULL AUTO_INCREMENT,
    reporter_id BIGINT NOT NULL,
    target_type VARCHAR(20) NOT NULL,              -- MEMBER, ARTICLE, COMMENT, POST
    target_id BIGINT NOT NULL,
    target_member_id BIGINT NOT NULL,              -- 대상을 쓴 회원
    reason VARCHAR(20) NOT NULL,                   -- SPAM, ABUSE, SEXUAL, FRAUD, PRIVACY, ETC
    detail VARCHAR(500) NULL,
    status VARCHAR(20) NOT NULL,                   -- RECEIVED, DISMISSED, ACTIONED
    resolved_by_id BIGINT NULL,
    resolved_at DATETIME(6) NULL,
    resolution_note VARCHAR(500) NULL,
    version BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_report_reporter_target (reporter_id, target_type, target_id),
    KEY idx_report_status_created (status, created_at),
    KEY idx_report_target_member (target_member_id),
    KEY idx_report_target (target_type, target_id, status),
    CONSTRAINT fk_report_reporter FOREIGN KEY (reporter_id) REFERENCES member (id)
);
