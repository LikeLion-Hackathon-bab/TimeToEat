-- 약관 동의 기록(#326). 가입 때 받는 필수·선택 동의와 철회를 한 줄씩 쌓는다. 고치거나 지우지 않는다.
-- 항목별 지금 상태는 (member_id, terms_type)의 마지막 줄이다. 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 여러 번 실행해도 된다. 형식은 Hibernate 6(MySQL 8)이 MemberAgreement 엔티티에서 만드는 DDL과 같다.
-- 기존 회원은 줄이 없어서 미동의로 보인다. Client가 다음 접속 때 약관 화면을 띄워 다시 받는다.
-- 되돌리기: 이전 버전 서버는 이 표를 쓰지 않으니 그대로 둔다(동의 기록이므로 지우지 않는다).
CREATE TABLE IF NOT EXISTS member_agreement (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    terms_type VARCHAR(30) NOT NULL,               -- AGE_14, SERVICE, PRIVACY, ALLERGY, MARKETING
    terms_version VARCHAR(20) NOT NULL,            -- 동의한 약관 버전(예: 2026-11-29)
    agreed BIT(1) NOT NULL,                        -- 1 = 동의, 0 = 철회·거부
    created_at DATETIME(6) NOT NULL,               -- 동의·철회 시각(KST)
    PRIMARY KEY (id),
    KEY idx_member_agreement_member_type (member_id, terms_type, id),
    CONSTRAINT fk_member_agreement_member FOREIGN KEY (member_id) REFERENCES member (id)
);
