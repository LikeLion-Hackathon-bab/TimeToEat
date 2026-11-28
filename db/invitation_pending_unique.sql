-- 같은 보낸이→받는이 PENDING 초대는 1건만(F40). MySQL 에는 부분 인덱스가 없어서, PENDING 일 때만 값이 있고
-- 나머지는 NULL 인 식 인덱스(MySQL 8.0.13+)를 쓴다. NULL 은 유일 검사에서 빠지므로 수락·거절·취소된 초대는 몇 건이든 남고,
-- 다시 초대하면 새 PENDING 1건이 들어간다. 앱은 두 회원 행을 id 순서로 잠근 뒤 existsPending 으로 막는다. 이 인덱스는 마지막 방어다.
-- JPA 로 표현할 수 없는 인덱스라 Hibernate 가 만든 새 DB 에도 이 파일을 적용한다. 여러 번 실행해도 된다.
--
-- 적용 전 확인(db/unique_guards_check.sql). 행이 나오면 아래 1) 이 가장 최근 PENDING 만 남기고 나머지를 CANCELLED 로 바꾼다:
--   SELECT inviter_id, invitee_id, COUNT(*) FROM invitation WHERE status = 'PENDING' GROUP BY 1, 2 HAVING COUNT(*) > 1;
-- status 열에 CANCELLED 가 있어야 한다(db/invitation_cancel.sql 을 먼저 적용).

-- 1) 중복 정리: 같은 쌍의 PENDING 중 id 가 가장 큰(최근) 것만 남긴다. 참여 정리와 같은 이유로 자기 조인 대신
--    남길 id 를 GROUP BY 로 먼저 고른다.
UPDATE invitation SET status = 'CANCELLED'
WHERE status = 'PENDING'
  AND id NOT IN (SELECT keep_id FROM (SELECT MAX(id) AS keep_id FROM invitation WHERE status = 'PENDING'
                                      GROUP BY inviter_id, invitee_id) k);

-- 2) 식 유일 인덱스(이미 있으면 건너뜀)
SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'invitation' AND index_name = 'uk_invitation_pending_pair');
SET @ddl := IF(@has = 0, 'ALTER TABLE invitation ADD UNIQUE INDEX uk_invitation_pending_pair ((CASE WHEN status = ''PENDING'' THEN inviter_id END), (CASE WHEN status = ''PENDING'' THEN invitee_id END))', 'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
