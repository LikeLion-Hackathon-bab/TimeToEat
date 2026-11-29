-- 약속 참석 확인(TimeToEat #345). 서버를 새 버전으로 띄우기 전에 한 번 적용한다(ddl-auto=validate).
-- 한 사람이 한 약속에 한 줄. kind 는 ANNOUNCEMENT(meeting_id = post_id) 또는 INVITATION(meeting_id = invitation_id).
-- 두 종류 약속을 한 표에 두어 외래키는 걸지 않는다. 형식은 Hibernate 6(MySQL 8)이 MeetingAttendance 엔티티에서 만드는 DDL과 같다.
-- 새 표만 만들어 기존 데이터는 건드리지 않는다. 여러 번 실행해도 된다.
CREATE TABLE IF NOT EXISTS meeting_attendance (
    id BIGINT NOT NULL AUTO_INCREMENT,
    kind VARCHAR(16) NOT NULL,
    meeting_id BIGINT NOT NULL,
    member_id BIGINT NOT NULL,
    attended BIT NOT NULL,                         -- 1 참석함, 0 못 갔어요. 줄이 없으면 확인 안 함
    responded_at DATETIME(6) NOT NULL,             -- 마지막으로 남긴 시각(KST)
    PRIMARY KEY (id),
    UNIQUE KEY uk_meeting_attendance (kind, meeting_id, member_id),
    KEY idx_meeting_attendance_member (member_id)
);
