-- 사장님 웹 v1(#805): 가게 신청·승인, 사장님 동네소식. 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 순서: coupon_redemption.sql·moderation.sql 다음, suspension_appeal.sql(#802) 다음. #802 와 겹치는 표·열은 없어 어느 쪽이 먼저 들어가도 된다.
-- 형식은 Hibernate 6(MySQL 8)이 Merchant·OwnerApplication·OwnerNews 엔티티에서 만드는 DDL과 같다.
-- 가게 이름·주소·전화는 사장님이 직접 적은 값만 둔다. 카카오 장소 검색 결과는 저장하지 않고 장소 id 와 링크만 둔다.
-- 사업자등록번호는 원문 없이 HMAC(64자)과 끝 4자리만 둔다. 등록증 사진 주소는 결정 30일 뒤 지운다(OwnerDocumentSweeper).

-- 가게: 이미 있는 가맹점은 승인된 것으로 둔다(기본값 APPROVED)
ALTER TABLE merchant ADD COLUMN address VARCHAR(200) NULL;
ALTER TABLE merchant ADD COLUMN phone VARCHAR(20) NULL;
ALTER TABLE merchant ADD COLUMN kakao_place_id VARCHAR(20) NULL;
ALTER TABLE merchant ADD COLUMN kakao_place_url VARCHAR(100) NULL;
ALTER TABLE merchant ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT 'APPROVED';   -- PENDING|APPROVED|REJECTED|SUSPENDED|CLOSED(마지막 사장님 탈퇴, 새 SQL 필요 없음)
ALTER TABLE merchant ADD COLUMN approved_at DATETIME(6) NULL;
ALTER TABLE merchant ADD COLUMN approved_by BIGINT NULL;
CREATE INDEX idx_merchant_status ON merchant (status);

CREATE TABLE IF NOT EXISTS owner_application (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,                     -- 신청한 회원(탈퇴하면 WithdrawalDataEraser 가 행을 지운다)
    merchant_id BIGINT NOT NULL,
    submitted_name VARCHAR(100) NULL,              -- 신청할 때 적은 가게 값. 다시 신청하면 가게 줄은 바뀌어도 이 값은 남는다(#819)
    submitted_address VARCHAR(200) NULL,
    submitted_phone VARCHAR(20) NULL,
    submitted_kakao_place_url VARCHAR(100) NULL,
    business_number_hash VARCHAR(64) NOT NULL,
    business_number_last4 VARCHAR(4) NOT NULL,
    certificate_image_key VARCHAR(200) NULL,          -- 비공개 저장소 키 owner-docs/{회원번호}/...(CDN 주소 아님)
    certificate_purged_at DATETIME(6) NULL,
    business_status VARCHAR(16) NOT NULL,          -- UNCHECKED|ACTIVE|CLOSED
    terms_version VARCHAR(20) NOT NULL,            -- 동의한 사장님 약관 버전
    status VARCHAR(16) NOT NULL,                   -- PENDING|APPROVED|REJECTED
    decision_reason VARCHAR(300) NULL,
    decided_at DATETIME(6) NULL,
    decided_by BIGINT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_owner_application_member (member_id, id),
    KEY idx_owner_application_status (status, id),
    KEY idx_owner_application_business (business_number_hash),
    KEY idx_owner_application_decided (decided_at),
    KEY fk_owner_application_merchant (merchant_id),
    CONSTRAINT fk_owner_application_merchant FOREIGN KEY (merchant_id) REFERENCES merchant (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS owner_news (
    id BIGINT NOT NULL AUTO_INCREMENT,
    merchant_id BIGINT NOT NULL,
    author_id BIGINT NOT NULL,
    kind VARCHAR(30) NOT NULL,                     -- COMMERCIAL_NEWS|DISCOUNT_NEWS|MEAL_NEWS
    title VARCHAR(60) NOT NULL,
    body VARCHAR(1000) NOT NULL,
    image_url VARCHAR(500) NULL,
    start_at DATETIME(6) NOT NULL,
    end_at DATETIME(6) NOT NULL,
    status VARCHAR(16) NOT NULL,                   -- POSTED|HIDDEN|DELETED
    hidden_reason VARCHAR(300) NULL,
    version BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_owner_news_merchant (merchant_id, id),
    KEY idx_owner_news_feed (status, start_at, end_at),
    CONSTRAINT fk_owner_news_merchant FOREIGN KEY (merchant_id) REFERENCES merchant (id) ON DELETE CASCADE
);
