-- 정지 회원 이의 제기(#801). moderation.sql 다음에 한 번 적용한다(ddl-auto=validate).
-- 표 추가만 하므로 병합 전에 먼저 넣어도 된다. 여러 번 돌려도 같다.
-- 되돌리기: 앱만 이전 버전으로(표는 둬도 이전 앱이 무시).

CREATE TABLE IF NOT EXISTS suspension_appeal (
    id BIGINT NOT NULL AUTO_INCREMENT,
    member_id BIGINT NOT NULL,
    suspension_ref BIGINT NOT NULL,                -- 그 정지의 moderation_action id, 기록 없이 정지된 경우 0
    reason VARCHAR(1000) NOT NULL,
    status VARCHAR(20) NOT NULL,                   -- PENDING, ACCEPTED, REJECTED
    decision_note VARCHAR(300) NULL,
    decided_by BIGINT NULL,
    decided_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    version BIGINT NOT NULL DEFAULT 0,
    PRIMARY KEY (id),
    UNIQUE KEY uk_suspension_appeal_once (member_id, suspension_ref),
    KEY idx_suspension_appeal_status (status, id)
);
