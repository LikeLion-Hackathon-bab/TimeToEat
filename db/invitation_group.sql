-- 그룹 초대(#399). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). invitation_expiry.sql 뒤.
-- 여러 번 실행해도 결과가 같다. 기존 표는 건드리지 않는다(1:1 초대는 그대로).
-- invitation_group: 보낸 사람 한 명이 여러 친구에게 보낸 묶음. 받은 사람마다 invitation 행이 하나씩 있다.
--   status OPEN(답 받는 중) → CONFIRMED(수락한 사람으로 방 확정) 또는 CLOSED(취소·수락 없음·해산).
--   idempotency_key: 같은 요청 재전송이면 같은 그룹을 돌려준다(보낸 사람마다 유일).
-- invitation_group_member: 어느 invitation 이 어느 그룹인지. 한 초대는 그룹 하나에만.
-- confirmed_invitation_group_meeting: 그룹 대기실 결과(시간·장소·식당). 그룹마다 하나.

CREATE TABLE IF NOT EXISTS invitation_group (
    id              BIGINT       NOT NULL AUTO_INCREMENT,
    inviter_id      BIGINT       NOT NULL,
    message         VARCHAR(255) NULL,
    status          VARCHAR(20)  NOT NULL,
    close_reason    VARCHAR(20)  NULL,
    idempotency_key VARCHAR(64)  NULL,
    created_at      DATETIME(6)  NOT NULL,
    expires_at      DATETIME(6)  NOT NULL,
    confirmed_at    DATETIME(6)  NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_invitation_group_idem (inviter_id, idempotency_key),
    KEY idx_invitation_group_status_expires (status, expires_at),
    CONSTRAINT fk_invitation_group_inviter FOREIGN KEY (inviter_id) REFERENCES member (id)
);

CREATE TABLE IF NOT EXISTS invitation_group_member (
    invitation_id BIGINT NOT NULL,
    group_id      BIGINT NOT NULL,
    PRIMARY KEY (invitation_id),
    KEY idx_invitation_group_member_group (group_id),
    CONSTRAINT fk_igm_invitation FOREIGN KEY (invitation_id) REFERENCES invitation (id) ON DELETE CASCADE,
    CONSTRAINT fk_igm_group FOREIGN KEY (group_id) REFERENCES invitation_group (id) ON DELETE CASCADE
);

CREATE TABLE IF NOT EXISTS confirmed_invitation_group_meeting (
    group_id   BIGINT       NOT NULL,
    meeting_at DATETIME(6)  NOT NULL,
    location   VARCHAR(255) NOT NULL,
    restaurant VARCHAR(255) NOT NULL,
    PRIMARY KEY (group_id),
    CONSTRAINT fk_cigm_group FOREIGN KEY (group_id) REFERENCES invitation_group (id) ON DELETE CASCADE
);

-- 확인: SHOW TABLES LIKE 'invitation_group%'; SHOW TABLES LIKE 'confirmed_invitation_group_meeting';
-- 되돌리기(이전 버전으로 돌아갈 때): 표는 두어도 된다(이전 앱은 읽지 않는다). 그룹에 묶인 대기 중 초대는 1:1 초대처럼 보인다.
--   깔끔히 지우려면: UPDATE invitation SET status='CANCELLED' WHERE status='PENDING' AND id IN (SELECT invitation_id FROM invitation_group_member);
--   DROP TABLE confirmed_invitation_group_meeting; DROP TABLE invitation_group_member; DROP TABLE invitation_group;
