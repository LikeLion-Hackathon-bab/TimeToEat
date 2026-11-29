-- 친구 끊기(#324). 끊은 두 회원을 작은 id·큰 id로 한 행에 남긴다. FriendDirectory 가 이 쌍을 친구에서 뺀다.
-- 추천 코드 기록(referral_code)은 그대로 둔다. unlinked_by 는 먼저 끊은 회원.
-- 끊은 사람이 추천 코드를 등록하거나, 끊은 뒤 만든 코드로 다시 맺으면 그 쌍의 행을 지운다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 여러 번 실행해도 된다.
-- 형식은 Hibernate 6(MySQL 8)이 FriendUnlink 엔티티에서 만드는 표와 같다(기본 키 열 순서만 low, high 로 둠).
-- 되돌리기: 이전 버전 서버는 이 표를 쓰지 않으니 그대로 둬도 된다. 지우면 끊은 친구가 다시 친구로 보인다. DROP TABLE friend_unlink;
CREATE TABLE IF NOT EXISTS friend_unlink (
    member_low_id BIGINT NOT NULL,
    member_high_id BIGINT NOT NULL,
    unlinked_by BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_low_id, member_high_id),
    KEY idx_friend_unlink_high (member_high_id)
);
