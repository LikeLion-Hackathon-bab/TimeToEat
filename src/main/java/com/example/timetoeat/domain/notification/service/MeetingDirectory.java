package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/**
 * 알림에 필요한 약속·대기실 정보를 읽는다(#586). 공고·1:1 초대·그룹 초대 세 종류의 표가 달라서 종류마다 SQL 이 다르다.
 * 알림은 커밋 뒤 다른 스레드에서 만들어지므로 사건에 실린 값 대신 지금 DB 상태를 다시 읽는다.
 * 읽기만 한다. 트랜잭션 없이 문장마다 끝난다.
 */
final class MeetingDirectory {

    /** 확정 약속. code 는 dedup 키·이동 경로에 쓰는 종류 글자(A 공고, I 초대, G 그룹). receivers 는 지금 명단. */
    record Meeting(String code, LocalDateTime meetingAt, String restaurant, String url, List<Long> receivers) {}

    /** 리마인더 대상. meetingAt 은 대상을 찾을 때 읽은 만날 시각이다(같은 대상인지 볼 때 쓴다). */
    record Target(RoomKind kind, Long id, LocalDateTime meetingAt) {}

    /** 공고 대기실. round 는 마감 회차(expired_at)라 다시 모집하면 바뀐다. */
    record AnnouncementRoom(Long ownerId, String location, LocalDateTime round) {}

    private final JdbcTemplate jdbc;

    MeetingDirectory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 확정 약속 정보. includeCancelled=false 면 취소된 약속은 비어 있다(#331): 알림은 커밋 뒤 다른 스레드에서 만들어져
     * 그 사이 취소될 수 있으니 확정·리마인더·빠짐 알림은 보낼 때 상태를 다시 본다. 취소 알림만 취소된 약속을 읽는다.
     */
    Optional<Meeting> meeting(RoomKind kind, Long id, boolean includeCancelled) {
        String onlyConfirmed = includeCancelled ? "" : " and status = 'CONFIRMED'";
        if (kind == RoomKind.ANNOUNCEMENT) {
            var rows = jdbc.queryForList("select p.member_id, p.meeting_at, cm.restaurant from confirmed_meeting cm "
                    + "join post p on p.id = cm.post_id where cm.post_id=?" + onlyConfirmed.replace("status", "cm.status"), id);
            if (rows.isEmpty()) return Optional.empty();
            var row = rows.get(0);
            return Optional.of(new Meeting("A", toLocal(row.get("meeting_at")), (String) row.get("restaurant"),
                    "/meeting?type=ANNOUNCEMENT&id=" + id,
                    announcementMembers(id, ((Number) row.get("member_id")).longValue())));
        }
        if (kind == RoomKind.INVITATION_GROUP) {
            var rows = jdbc.queryForList("select meeting_at, restaurant from confirmed_invitation_group_meeting where group_id=?" + onlyConfirmed, id);
            if (rows.isEmpty()) return Optional.empty();
            var row = rows.get(0);
            return Optional.of(new Meeting("G", toLocal(row.get("meeting_at")), (String) row.get("restaurant"),
                    "/meeting?type=INVITATION_GROUP&id=" + id, groupMembers(id)));
        }
        var rows = jdbc.queryForList("select meeting_at, restaurant from confirmed_invitation_meeting where invitation_id=?" + onlyConfirmed, id);
        if (rows.isEmpty()) return Optional.empty();
        var row = rows.get(0);
        return Optional.of(new Meeting("I", toLocal(row.get("meeting_at")), (String) row.get("restaurant"),
                "/meeting?type=INVITATION&id=" + id, invitationMembers(id)));
    }

    /** status=CONFIRMED 이고 from < meeting_at <= until 인 약속. (status, meeting_at)·(meeting_at) 색인만 읽고 끝난다. */
    List<Target> confirmedBetween(LocalDateTime from, LocalDateTime until) {
        var out = new ArrayList<Target>();
        out.addAll(jdbc.query("select cm.post_id, p.meeting_at from confirmed_meeting cm join post p on p.id = cm.post_id "
                + "where cm.status = 'CONFIRMED' and p.meeting_at > ? and p.meeting_at <= ?", target(RoomKind.ANNOUNCEMENT), from, until));
        out.addAll(jdbc.query("select invitation_id, meeting_at from confirmed_invitation_meeting "
                + "where status = 'CONFIRMED' and meeting_at > ? and meeting_at <= ?", target(RoomKind.INVITATION), from, until));
        out.addAll(jdbc.query("select group_id, meeting_at from confirmed_invitation_group_meeting "
                + "where status = 'CONFIRMED' and meeting_at > ? and meeting_at <= ?", target(RoomKind.INVITATION_GROUP), from, until));
        return out;
    }

    private static RowMapper<Target> target(RoomKind kind) {
        return (rs, i) -> new Target(kind, rs.getLong(1), toLocal(rs.getObject(2)));
    }

    Optional<AnnouncementRoom> announcementRoom(Long postId) {
        var post = jdbc.queryForList("select member_id, location, expired_at from post where id=?", postId);
        if (post.isEmpty()) return Optional.empty();
        var row = post.get(0);
        return Optional.of(new AnnouncementRoom(((Number) row.get("member_id")).longValue(), (String) row.get("location"),
                toLocal(row.get("expired_at"))));
    }

    /** 공고 명단: 올린 사람 + 참여자(참여 순). */
    List<Long> announcementMembers(Long postId, Long ownerId) {
        var set = new LinkedHashSet<Long>();
        set.add(ownerId);
        set.addAll(jdbc.queryForList("select member_id from participation where post_id=? order by id", Long.class, postId));
        return List.copyOf(set);
    }

    /** 1:1 초대 명단: 보낸 사람, 받은 사람. */
    List<Long> invitationMembers(Long invitationId) {
        var rows = jdbc.queryForList("select inviter_id, invitee_id from invitation where id=?", invitationId);
        if (rows.isEmpty()) return List.of();
        var row = rows.get(0);
        return List.of(((Number) row.get("inviter_id")).longValue(), ((Number) row.get("invitee_id")).longValue());
    }

    /** 그룹 대기실 명단: 보낸 사람 + 수락한 사람(#399). */
    List<Long> groupMembers(Long groupId) {
        var set = new LinkedHashSet<Long>();
        set.addAll(jdbc.queryForList("select inviter_id from invitation_group where id=?", Long.class, groupId));
        if (set.isEmpty()) return List.of();
        set.addAll(jdbc.queryForList("select i.invitee_id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id=? and i.status='APPROVED' order by i.id", Long.class, groupId));
        return List.copyOf(set);
    }

    private static LocalDateTime toLocal(Object v) {
        if (v instanceof LocalDateTime l) return l;
        if (v instanceof Timestamp t) return t.toLocalDateTime();
        return v == null ? null : LocalDateTime.parse(v.toString().replace(' ', 'T'));
    }
}
