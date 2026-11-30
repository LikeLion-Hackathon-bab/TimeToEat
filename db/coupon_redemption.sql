-- 쿠폰 사용 코드와 가맹점 직원 승인(#355). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 문장마다 따로 실행되고, 이미 있는 열·색인·표는 migrate.sh 가 건너뛴다(1050·1060·1061). 다시 실행해도 된다.
-- 4) 의 식 열·유일 키는 Hibernate 가 만들지 못하므로 새 DB 에도 꼭 적용한다.

-- 1) 가맹점과 직원. 관리 화면이 없어 SQL 로 등록한다.
--    예) INSERT INTO merchant(name, created_at, updated_at) VALUES ('밥집 1호점', NOW(6), NOW(6));
--        INSERT INTO merchant_staff(merchant_id, member_id, created_at, updated_at) VALUES (1, 42, NOW(6), NOW(6));
CREATE TABLE IF NOT EXISTS merchant (
    id BIGINT NOT NULL AUTO_INCREMENT,
    name VARCHAR(100) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id)
);

CREATE TABLE IF NOT EXISTS merchant_staff (
    id BIGINT NOT NULL AUTO_INCREMENT,
    merchant_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_merchant_staff_member UNIQUE (member_id),          -- 한 회원은 한 가맹점 직원
    CONSTRAINT fk_merchant_staff_merchant FOREIGN KEY (merchant_id) REFERENCES merchant (id),
    CONSTRAINT fk_merchant_staff_member FOREIGN KEY (member_id) REFERENCES member (id)
);

-- 2) 쿠폰 사용 조건. 모두 NULL 이면 조건 없음(지금 쿠폰과 같음).
ALTER TABLE member_coupon ADD COLUMN merchant_id BIGINT NULL;       -- NULL = 모든 가맹점
ALTER TABLE member_coupon ADD COLUMN valid_from DATE NULL;          -- 이 날짜부터 사용(KST)
ALTER TABLE member_coupon ADD COLUMN usable_from TIME NULL;         -- 하루 중 사용 시작 시각(KST)
ALTER TABLE member_coupon ADD COLUMN usable_until TIME NULL;        -- 하루 중 사용 끝 시각(KST, 이 시각 전까지)
ALTER TABLE member_coupon ADD COLUMN min_order_amount INT NULL;     -- 최소 주문 금액(원). 직원이 확인하고 체크한다

-- 3) 사용 코드. 6자리 숫자, 120초 유효. PENDING → APPROVED(직원 승인, 쿠폰 사용 처리) / CANCELLED / EXPIRED
CREATE TABLE IF NOT EXISTS coupon_redemption (
    id BIGINT NOT NULL AUTO_INCREMENT,
    coupon_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    code VARCHAR(6) NOT NULL,
    status VARCHAR(16) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    approved_at DATETIME(6) NULL,
    approved_by_id BIGINT NULL,
    merchant_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_coupon_redemption_coupon (coupon_id),
    KEY idx_coupon_redemption_status (status, expires_at),
    KEY idx_coupon_redemption_merchant (merchant_id, approved_at),
    CONSTRAINT fk_coupon_redemption_coupon FOREIGN KEY (coupon_id) REFERENCES member_coupon (id),
    CONSTRAINT fk_coupon_redemption_member FOREIGN KEY (member_id) REFERENCES member (id)
);

-- 4) 쓰고 있는 코드는 하나만, 쿠폰 한 장에 쓰고 있는 코드는 하나만, 승인은 쿠폰 한 장에 한 번만.
--    상태가 맞을 때만 값이 생기는 식 열에 유일 키를 건다(NULL 은 여러 행 가능).
ALTER TABLE coupon_redemption ADD COLUMN active_code VARCHAR(6)
    GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN code END) STORED;
ALTER TABLE coupon_redemption ADD COLUMN active_coupon_id BIGINT
    GENERATED ALWAYS AS (CASE WHEN status = 'PENDING' THEN coupon_id END) STORED;
ALTER TABLE coupon_redemption ADD COLUMN approved_coupon_id BIGINT
    GENERATED ALWAYS AS (CASE WHEN status = 'APPROVED' THEN coupon_id END) STORED;
CREATE UNIQUE INDEX uk_coupon_redemption_active_code ON coupon_redemption (active_code);
CREATE UNIQUE INDEX uk_coupon_redemption_active_coupon ON coupon_redemption (active_coupon_id);
CREATE UNIQUE INDEX uk_coupon_redemption_approved_coupon ON coupon_redemption (approved_coupon_id);
