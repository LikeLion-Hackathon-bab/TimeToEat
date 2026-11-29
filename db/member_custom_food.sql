-- 온보딩·프로필 수정에서 직접 입력한 좋아하는/싫어하는 음식(customLikedLabels, customDislikedLabels). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 형식은 Hibernate 6(MySQL 8)이 MemberCustomFood 엔티티(type은 @JdbcTypeCode VARCHAR, length 16)에서 만드는 DDL과 같다.
CREATE TABLE IF NOT EXISTS member_custom_food (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    type VARCHAR(16) NOT NULL,
    label VARCHAR(20) NOT NULL,
    sort_order INT NOT NULL,
    PRIMARY KEY (id),
    KEY idx_mcf_member_type (member_id, type),
    CONSTRAINT fk_member_custom_food_member FOREIGN KEY (member_id) REFERENCES member (id)
);
