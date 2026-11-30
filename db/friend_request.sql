-- 회원 검색·친구 요청(#352). 친구 요청 표와 요청 수락으로 맺은 친구 표를 만든다.
-- 추천 코드로 맺은 친구(referral_code)는 그대로 두고, FriendDirectory 가 두 표를 합쳐 친구로 본다.
-- friend_request.pending_key 는 대기 중일 때만 '작은id:큰id', 닫히면 NULL. 그래서 두 사람 사이 대기 요청은 방향과 상관없이 하나뿐이다.
-- 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate). 여러 번 실행해도 된다.
-- 형식은 Hibernate 6(MySQL 8)이 FriendRequest·Friendship 엔티티에서 만드는 표와 같다.
-- 되돌리기: 이전 버전 서버는 두 표를 쓰지 않으니 그대로 둬도 된다. 지우면 요청으로 맺은 친구가 사라진다.
--   DROP TABLE friendship; DROP TABLE friend_request;
CREATE TABLE IF NOT EXISTS friend_request (
    id BIGINT NOT NULL AUTO_INCREMENT,
    requester_id BIGINT NOT NULL,
    receiver_id BIGINT NOT NULL,
    status VARCHAR(16) NOT NULL,
    pending_key VARCHAR(41) NULL,
    created_at DATETIME(6) NOT NULL,
    responded_at DATETIME(6) NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_friend_request_pending (pending_key),
    KEY idx_friend_request_receiver (receiver_id, status),
    KEY idx_friend_request_requester (requester_id, status)
);

CREATE TABLE IF NOT EXISTS friendship (
    member_low_id BIGINT NOT NULL,
    member_high_id BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL,
    PRIMARY KEY (member_low_id, member_high_id),
    KEY idx_friendship_high (member_high_id)
);
