-- 고객 문의(#358). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 형식은 Hibernate 6(MySQL 8)이 Inquiry 엔티티에서 만드는 DDL과 같다. 회원 행이 지워지면 문의도 지운다.
CREATE TABLE IF NOT EXISTS inquiry (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    category VARCHAR(16) NOT NULL,                 -- ACCOUNT|BUG|MEETING|COUPON|PRIVACY|ETC
    title VARCHAR(60) NOT NULL,
    content VARCHAR(2000) NOT NULL,
    reply_email VARCHAR(254) NULL,
    app_version VARCHAR(32) NULL,
    status VARCHAR(16) NOT NULL,                   -- RECEIVED|ANSWERED
    answer TEXT NULL,
    answered_at DATETIME(6) NULL,
    idempotency_key VARCHAR(64) NULL,              -- 같은 회원이 같은 키로 다시 보내면 같은 문의
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_inquiry_member_idempotency_key (member_id, idempotency_key),
    KEY idx_inquiry_member_created_at (member_id, created_at),
    CONSTRAINT fk_inquiry_member FOREIGN KEY (member_id) REFERENCES member (id) ON DELETE CASCADE
);
