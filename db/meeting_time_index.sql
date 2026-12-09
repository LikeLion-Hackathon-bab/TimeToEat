-- 만날 시각 색인 3개(TimeToEat #596). 서버를 새 버전으로 띄우기 전이나 뒤 아무 때나 한 번 적용한다(색인은 validate 가 보지 않는다).
-- 약속 리마인더가 1분마다(20~22시엔 2번) 확정 약속을 만날 시각 범위로 찾고, 공고 목록은 다시 열릴 수 있는 마감 공고를
-- 만날 시각 전으로 찾는다. 색인이 없어 확정 약속·공고 표 전체를 읽었다. 약속과 공고는 지우지 않아 계속 쌓인다.
--   post(meeting_at): 리마인더 join(post 쪽에 status 조건이 없어 meeting_at 만) + 마감 공고 목록(앞으로의 공고만 읽음)
--   confirmed_invitation_meeting·confirmed_invitation_group_meeting(status, meeting_at): 리마인더가 색인만 읽고 끝난다
-- InnoDB 온라인 DDL 이라 쓰기를 막지 않는다. 여러 번 실행해도 된다(이미 있으면 건너뜀).
-- 되돌리기:
--   ALTER TABLE post DROP INDEX idx_post_meeting_at;
--   ALTER TABLE confirmed_invitation_meeting DROP INDEX idx_cim_status_meeting_at;
--   ALTER TABLE confirmed_invitation_group_meeting DROP INDEX idx_cigm_status_meeting_at;
SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'post' AND index_name = 'idx_post_meeting_at');
SET @ddl := IF(@has = 0, 'ALTER TABLE post ADD INDEX idx_post_meeting_at (meeting_at)', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'confirmed_invitation_meeting' AND index_name = 'idx_cim_status_meeting_at');
SET @ddl := IF(@has = 0, 'ALTER TABLE confirmed_invitation_meeting ADD INDEX idx_cim_status_meeting_at (status, meeting_at)', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @has := (SELECT COUNT(*) FROM information_schema.statistics
             WHERE table_schema = DATABASE() AND table_name = 'confirmed_invitation_group_meeting' AND index_name = 'idx_cigm_status_meeting_at');
SET @ddl := IF(@has = 0, 'ALTER TABLE confirmed_invitation_group_meeting ADD INDEX idx_cigm_status_meeting_at (status, meeting_at)', 'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
