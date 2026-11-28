-- participation_unique.sql, invitation_pending_unique.sql 적용 전 점검. 읽기만 한다.
-- 행이 하나도 없으면 바로 적용해도 된다. 행이 나오면 두 파일의 1) 정리 단계가 그 행들을 정리한다(참여는 먼저 들어온 행만 남김,
-- 초대는 가장 최근 PENDING 만 남기고 CANCELLED). 정리 전에 아래 결과를 저장해 두면 나중에 확인할 수 있다.

-- 같은 공고에 두 번 참여한 회원. 공고 상태·정원도 같이 본다: 중복 참여 때문에 정원이 찬 것으로 마감된 공고는
-- 정리 뒤에도 상태가 그대로 남으니, 필요하면 운영자가 따로 판단한다.
SELECT p.post_id, p.member_id, COUNT(*) AS cnt, GROUP_CONCAT(p.id ORDER BY p.id) AS ids,
       po.status AS post_status, po.target_count,
       (SELECT COUNT(DISTINCT p2.member_id) FROM participation p2 WHERE p2.post_id = p.post_id) AS distinct_members
FROM participation p JOIN post po ON po.id = p.post_id
GROUP BY p.post_id, p.member_id, po.status, po.target_count HAVING COUNT(*) > 1;

-- 같은 보낸이→받는이 PENDING 초대가 2건 이상
SELECT inviter_id, invitee_id, COUNT(*) AS cnt, GROUP_CONCAT(id ORDER BY id) AS ids
FROM invitation WHERE status = 'PENDING' GROUP BY inviter_id, invitee_id HAVING COUNT(*) > 1;

-- 식 인덱스에 필요한 MySQL 버전(8.0.13 이상)
SELECT VERSION();
