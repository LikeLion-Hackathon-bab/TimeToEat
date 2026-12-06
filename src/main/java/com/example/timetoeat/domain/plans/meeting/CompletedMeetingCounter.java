package com.example.timetoeat.domain.plans.meeting;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

/** 마이페이지 통계(#357)용: 기간 안에 이미 만난 확정 약속 수(공고 + 초대 + 그룹 초대). meetingAt 은 Asia/Seoul 벽시계. */
@Component
@RequiredArgsConstructor
public class CompletedMeetingCounter {
    private final MeetingRepository meetings;
    private final ConfirmedInvitationRepository invitationResults;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationStore groups;
    private final org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate jdbc;

    /** [from, until) 사이의 약속. until 은 호출자가 '지금'과 기간 끝 중 이른 쪽으로 준다. */
    @Transactional(readOnly = true)
    public long count(long viewer, LocalDateTime from, LocalDateTime until) {
        if (!from.isBefore(until)) return 0;
        return meetings.countVisibleBetween(viewer, from, until)
                + invitationResults.countVisibleBetween(viewer, from, until)
                + groups.countVisibleBetween(viewer, from, until); // 그룹 초대 밥약(#441). 세 종류 모두 취소된 약속은 뺀다
    }

    /**
     * 여러 회원의 지난 확정 약속 수(공고 + 초대 + 그룹 초대, 취소 제외)를 한 번에 센다(N-B7 승인제 신청 목록).
     * 회원마다 count 를 부르면 신청자 수만큼 질의가 늘어서 묶어 센다. 없는 회원은 0.
     */
    @Transactional(readOnly = true)
    public java.util.Map<Long, Long> countByMembers(java.util.Collection<Long> memberIds, LocalDateTime until) {
        var out = new java.util.HashMap<Long, Long>();
        if (memberIds.isEmpty()) return out;
        var params = new org.springframework.jdbc.core.namedparam.MapSqlParameterSource()
                .addValue("ids", memberIds).addValue("until", until);
        jdbc.query("""
                select who, count(*) from (
                  select x.member_id who, p.id k from participation x join post p on p.id = x.post_id
                    join confirmed_meeting c on c.post_id = p.id
                    where x.member_id in (:ids) and c.status = 'CONFIRMED' and p.meeting_at < :until
                  union
                  select p.member_id, p.id from post p join confirmed_meeting c on c.post_id = p.id
                    where p.member_id in (:ids) and c.status = 'CONFIRMED' and p.meeting_at < :until
                ) t group by who
                """, params, rs -> { out.merge(rs.getLong(1), rs.getLong(2), Long::sum); });
        jdbc.query("""
                select who, count(*) from (
                  select i.inviter_id who, m.invitation_id k from confirmed_invitation_meeting m join invitation i on i.id = m.invitation_id
                    where i.inviter_id in (:ids) and m.status = 'CONFIRMED' and m.meeting_at < :until
                  union
                  select i.invitee_id, m.invitation_id from confirmed_invitation_meeting m join invitation i on i.id = m.invitation_id
                    where i.invitee_id in (:ids) and m.status = 'CONFIRMED' and m.meeting_at < :until
                ) t group by who
                """, params, rs -> { out.merge(rs.getLong(1), rs.getLong(2), Long::sum); });
        jdbc.query("""
                select who, count(*) from (
                  select g.inviter_id who, c.group_id k from confirmed_invitation_group_meeting c join invitation_group g on g.id = c.group_id
                    where g.inviter_id in (:ids) and c.status = 'CONFIRMED' and c.meeting_at < :until
                  union
                  select i.invitee_id, c.group_id from confirmed_invitation_group_meeting c
                    join invitation_group_member gm on gm.group_id = c.group_id join invitation i on i.id = gm.invitation_id
                    where i.invitee_id in (:ids) and i.status = 'APPROVED' and c.status = 'CONFIRMED' and c.meeting_at < :until
                ) t group by who
                """, params, rs -> { out.merge(rs.getLong(1), rs.getLong(2), Long::sum); });
        return out;
    }
}
