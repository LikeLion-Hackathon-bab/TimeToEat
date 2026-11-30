-- #356 메뉴 추천 기록(추천 한 번 = 한 행)과 피드백. 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 형식은 Hibernate 6(MySQL 8)이 MenuRecommendation·MenuRecommendationFeedback 엔티티에서 만드는 DDL과 같다. 여러 번 실행해도 된다.
-- 90일 지난 기록은 RecommendationCleanupScheduler 가 하루 한 번 지운다.
-- 되돌리기: 이전 버전 서버는 이 표를 쓰지 않으니 그대로 둬도 된다. 지우려면
--   DROP TABLE menu_recommendation_feedback; DROP TABLE menu_recommendation;
-- personalized·taste_applied·allergy_filtered(#362 근거 표시)가 빠진 앞선 초안으로 이미 만들었다면 한 번 실행한다:
--   ALTER TABLE menu_recommendation ADD COLUMN personalized BIT(1) NOT NULL DEFAULT b'0',
--     ADD COLUMN taste_applied BIT(1) NOT NULL DEFAULT b'0', ADD COLUMN allergy_filtered BIT(1) NOT NULL DEFAULT b'0';
--   되돌리기: ALTER TABLE menu_recommendation DROP COLUMN personalized, DROP COLUMN taste_applied, DROP COLUMN allergy_filtered;
CREATE TABLE IF NOT EXISTS menu_recommendation (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    request_hash VARCHAR(64) NOT NULL,             -- topK·recentMode·최근 코드·관심 없음·취향 해시(SHA-256)
    recent_mode VARCHAR(16) NOT NULL,              -- EXCLUDE | PENALIZE
    items_json TEXT NOT NULL,                      -- [{code,label,score,reasons,rank,recent}]
    excluded_codes_json TEXT NOT NULL,
    personalized BIT(1) NOT NULL DEFAULT b'0',     -- 취향·알레르기나 최근 3일 식사를 반영했는가
    taste_applied BIT(1) NOT NULL DEFAULT b'0',    -- 취향·알레르기를 반영했는가
    allergy_filtered BIT(1) NOT NULL DEFAULT b'0', -- 등록한 알레르기 기준으로 걸렀는가
    selected_code VARCHAR(16) NULL,
    selected_label VARCHAR(100) NULL,
    selected_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    KEY idx_mr_member_created (member_id, created_at)
);

CREATE TABLE IF NOT EXISTS menu_recommendation_feedback (
    id BIGINT NOT NULL AUTO_INCREMENT,
    recommendation_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    type VARCHAR(24) NOT NULL,                     -- NOT_INTERESTED | GOOD | BAD
    code VARCHAR(16) NOT NULL DEFAULT '',          -- GOOD·BAD 는 ''
    label VARCHAR(100) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_mrf_reco_type_code (recommendation_id, type, code),
    KEY idx_mrf_member_type_created (member_id, type, created_at)
);
