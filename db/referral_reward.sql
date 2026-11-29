-- 추천 보상을 코드 등록 때가 아니라 가입한 사람의 첫 식사 인증 뒤에 준다(#354). 보상 재고 표를 더한다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 문장마다 따로 실행되고,
-- 이미 있는 열·색인·표는 migrate.sh 가 건너뛴다(1060·1061·1050). 다시 실행해도 된다.

-- 1) 추천 관계 상태. NULL = 아직 아무도 등록하지 않은 코드.
--    PENDING(등록함, 첫 인증 기다림) → QUALIFIED(첫 인증함, 재고가 없어 보상 대기) → REWARDED, 또는 기한이 지나 EXPIRED
ALTER TABLE referral_code ADD COLUMN reward_status VARCHAR(16) NULL;
ALTER TABLE referral_code ADD COLUMN qualified_at DATETIME(6) NULL;
ALTER TABLE referral_code ADD COLUMN rewarded_at DATETIME(6) NULL;
ALTER TABLE referral_code ADD COLUMN inviter_coupon_id BIGINT NULL;
ALTER TABLE referral_code ADD COLUMN invitee_coupon_id BIGINT NULL;
CREATE INDEX idx_referral_code_reward_status ON referral_code (reward_status);

-- 이전 버전에서 등록한 관계는 등록 때 가입한 사람이 이미 쿠폰을 받았다. 다시 주지 않게 REWARDED 로 둔다.
UPDATE referral_code SET reward_status = 'REWARDED', rewarded_at = used_at
 WHERE used_by_id IS NOT NULL AND reward_status IS NULL;

-- 2) 같은 보상이 두 번 나가지 않게 하는 지급 키(예: REFERRAL:12:INVITEE). NULL 은 여러 행 가능.
ALTER TABLE member_coupon ADD COLUMN source_key VARCHAR(64) NULL;
ALTER TABLE member_coupon ADD CONSTRAINT uk_member_coupon_source_key UNIQUE (source_key);

-- 3) 보상 재고. 행이 없는 보상은 수량 제한이 없다(지금과 같음).
--    키: REFERRAL(추천 한 건 = 두 사람 쿠폰), CHALLENGE_WEEK, CHALLENGE_MONTH
--    예) 추천 보상 500건: INSERT INTO reward_stock(reward_key, total_quantity, issued_count) VALUES ('REFERRAL', 500, 0);
--        더 채우기:       UPDATE reward_stock SET total_quantity = total_quantity + 100 WHERE reward_key = 'REFERRAL';
CREATE TABLE IF NOT EXISTS reward_stock (
    reward_key VARCHAR(32) NOT NULL,
    total_quantity INT NOT NULL,
    issued_count INT NOT NULL DEFAULT 0,
    PRIMARY KEY (reward_key),
    CONSTRAINT chk_reward_stock_count CHECK (issued_count >= 0 AND total_quantity >= 0)
);

-- 4) 초대 코드를 등록한 카카오 계정의 HMAC 값(회원과 잇지 않음). 탈퇴 뒤 같은 카카오로 다시 가입해 또 등록하는 것을 막는다.
--    1년 지난 행은 서버 정리 작업이 지운다. 이 표가 생기기 전에 등록한 회원은 기록이 없다(새 등록부터 적용).
CREATE TABLE IF NOT EXISTS referral_identity (
    identity_hash VARCHAR(64) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (identity_hash),
    KEY idx_referral_identity_created (created_at)
);
