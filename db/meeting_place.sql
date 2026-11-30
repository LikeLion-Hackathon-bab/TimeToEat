-- 확정한 식당 위치(TimeToEat #470). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 밥약 상세 지도에 쓴다. 새 표만 만들고 기존 데이터는 건드리지 않는다. 좌표 없이 확정된 옛 밥약에는 행이 없다.
-- kind: ANNOUNCEMENT(ref_id=post_id), INVITATION(invitation_id), INVITATION_GROUP(group_id). 외래 키는 두지 않는다(종류마다 다른 표).
-- 되돌리기: 앱만 이전 버전으로(표는 남겨도 된다). 여러 번 실행해도 된다.
CREATE TABLE IF NOT EXISTS meeting_place (
    kind VARCHAR(24) NOT NULL,
    ref_id BIGINT NOT NULL,
    place_id VARCHAR(64) NULL,
    lat DOUBLE NOT NULL,
    lng DOUBLE NOT NULL,
    address VARCHAR(255) NULL,
    place_url VARCHAR(512) NULL,
    PRIMARY KEY (kind, ref_id)
);
