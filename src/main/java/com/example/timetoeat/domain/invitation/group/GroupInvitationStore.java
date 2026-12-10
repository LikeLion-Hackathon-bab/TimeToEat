package com.example.timetoeat.domain.invitation.group;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 그룹 초대 표 읽기·쓰기(#399). db/invitation_group.sql
 *
 * 잠금 순서: 그룹 행 → 초대 행. 수락·거절·취소·확정·나가기·결과 저장이 모두 그룹 행을 먼저 FOR UPDATE 로 잡는다.
 * 그래서 늦은 수락과 확정, 두 번 확정, 확정과 나가기가 그룹 행에서 차례로 처리된다.
 * 잠그는 읽기는 스냅숏을 만들지 않으므로, 잠금 뒤의 일반 읽기도 최신 커밋을 본다.
 */
@Repository
@RequiredArgsConstructor
public class GroupInvitationStore {

    public static final String OPEN = "OPEN", CONFIRMED = "CONFIRMED", CLOSED = "CLOSED";

    private final NamedParameterJdbcTemplate jdbc;

    public record Group(long id, long inviterId, String message, String status, String closeReason,
                        LocalDateTime createdAt, LocalDateTime expiresAt, LocalDateTime confirmedAt) {
        public boolean open() { return OPEN.equals(status); }
        public boolean confirmed() { return CONFIRMED.equals(status); }
        public boolean closed() { return CLOSED.equals(status); }
    }

    /** 그룹 안 초대 한 건. 받은 사람과 그 사람의 초대 상태. */
    public record Member(long invitationId, long inviteeId, String name, String profileImageUrl,
                         String status, LocalDateTime expiresAt) {}

    /** status: CONFIRMED | CANCELLED(#441). */
    public record Result(LocalDateTime meetingAt, String location, String restaurant, String status) {
        public boolean cancelled() { return "CANCELLED".equals(status); }
    }

    private static final String COLS = "g.id, g.inviter_id, g.message, g.status, g.close_reason, g.created_at, g.expires_at, g.confirmed_at";

    public Optional<Group> lock(long groupId) {
        return one("select " + COLS + " from invitation_group g where g.id = :id for update", Map.of("id", groupId));
    }

    /** 초대가 그룹 소속이면 그 그룹 행을 잠그고 돌려준다. 1:1 초대면 비어 있다. */
    public Optional<Group> lockOfInvitation(long invitationId) {
        return one("select " + COLS + " from invitation_group g join invitation_group_member m on m.group_id = g.id "
                + "where m.invitation_id = :iid for update", Map.of("iid", invitationId));
    }

    public Optional<Group> find(long groupId) {
        return one("select " + COLS + " from invitation_group g where g.id = :id", Map.of("id", groupId));
    }

    public Optional<Group> findByIdempotencyKey(long inviterId, String key) {
        return one("select " + COLS + " from invitation_group g where g.inviter_id = :inviter and g.idempotency_key = :key",
                Map.of("inviter", inviterId, "key", key));
    }

    public long insert(long inviterId, String message, String idempotencyKey, LocalDateTime now, LocalDateTime expiresAt) {
        var keys = new GeneratedKeyHolder();
        jdbc.update("insert into invitation_group(inviter_id, message, status, idempotency_key, created_at, expires_at) "
                        + "values (:inviter, :message, 'OPEN', :key, :now, :expires)",
                new MapSqlParameterSource().addValue("inviter", inviterId).addValue("message", message)
                        .addValue("key", idempotencyKey).addValue("now", now).addValue("expires", expiresAt),
                keys, new String[]{"id"});
        return Objects.requireNonNull(keys.getKey()).longValue();
    }

    public void addMember(long groupId, long invitationId) {
        jdbc.update("insert into invitation_group_member(invitation_id, group_id) values (:iid, :gid)",
                Map.of("iid", invitationId, "gid", groupId));
    }

    public List<Member> members(long groupId) {
        return jdbc.query("select i.id, i.invitee_id, m.username, m.profile_image_url, i.status, i.expires_at "
                        + "from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                        + "join member m on m.id = i.invitee_id where gm.group_id = :gid order by i.id",
                Map.of("gid", groupId),
                (rs, n) -> new Member(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), time(rs, 6)));
    }

    /** 확정 명단: 보낸 사람 + 지금 수락 상태인 받은 사람. */
    public List<Long> roster(Group g) {
        return rosters(List.of(g)).get(g.id());
    }

    /** 여러 그룹의 확정 명단을 쿼리 하나로(그룹 id → 보낸 사람 + 수락한 받은 사람, 초대 순). */
    public Map<Long, List<Long>> rosters(Collection<Group> groups) {
        var out = new LinkedHashMap<Long, List<Long>>();
        for (Group g : groups) out.computeIfAbsent(g.id(), id -> new ArrayList<>()).add(g.inviterId());
        if (out.isEmpty()) return out;
        jdbc.query("select gm.group_id, i.invitee_id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                        + "where gm.group_id in (:ids) and i.status = 'APPROVED' order by i.id",
                Map.of("ids", out.keySet()), rs -> { out.get(rs.getLong(1)).add(rs.getLong(2)); });
        return out;
    }

    /**
     * 지금 수락 상태인 받은 사람 id. 그룹 행을 잠근 뒤 부른다. 공유 잠금 읽기라 잠금 전에 잡힌 스냅숏이 아니라
     * 마지막으로 커밋된 수락까지 본다(잠금 순서 그룹 → 초대 그대로).
     */
    public List<Long> approvedInviteesLocked(long groupId) {
        return jdbc.queryForList("select i.invitee_id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id = :gid and i.status = 'APPROVED' order by i.id for share", Map.of("gid", groupId), Long.class);
    }

    public int count(long groupId, String invitationStatus) {
        Integer n = jdbc.queryForObject("select count(*) from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id = :gid and i.status = :status", Map.of("gid", groupId, "status", invitationStatus), Integer.class);
        return n == null ? 0 : n;
    }

    /** 아직 답할 수 있는(마감 전) 대기 초대 수. */
    public int livePending(long groupId, LocalDateTime now) {
        Integer n = jdbc.queryForObject("select count(*) from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id = :gid and i.status = 'PENDING' and i.expires_at > :now",
                Map.of("gid", groupId, "now", now), Integer.class);
        return n == null ? 0 : n;
    }

    public void setStatus(long groupId, String status, String closeReason, LocalDateTime confirmedAt) {
        jdbc.update("update invitation_group set status = :status, close_reason = :reason, "
                        + "confirmed_at = coalesce(:confirmedAt, confirmed_at) where id = :id",
                new MapSqlParameterSource().addValue("status", status).addValue("reason", closeReason)
                        .addValue("confirmedAt", confirmedAt).addValue("id", groupId));
    }

    /** 그룹 안 초대 중 from 상태인 것을 to 로. 바뀐 수. */
    public int moveInvitations(long groupId, String from, String to) {
        return jdbc.update("update invitation i join invitation_group_member gm on gm.invitation_id = i.id "
                + "set i.status = :to where gm.group_id = :gid and i.status = :from", Map.of("gid", groupId, "from", from, "to", to));
    }

    public int moveInvitation(long invitationId, String from, String to) {
        return jdbc.update("update invitation set status = :to where id = :id and status = :from",
                Map.of("id", invitationId, "from", from, "to", to));
    }

    public Optional<Long> invitationOf(long groupId, long inviteeId) {
        var ids = jdbc.queryForList("select i.id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id = :gid and i.invitee_id = :who", Map.of("gid", groupId, "who", inviteeId), Long.class);
        return ids.stream().findFirst();
    }

    public Optional<Long> groupOf(long invitationId) {
        return jdbc.queryForList("select group_id from invitation_group_member where invitation_id = :iid",
                Map.of("iid", invitationId), Long.class).stream().findFirst();
    }

    /** 초대 id → 그룹 id. 그룹이 아닌 초대는 빠진다. */
    public Map<Long, Long> groupsOf(Collection<Long> invitationIds) {
        if (invitationIds.isEmpty()) return Map.of();
        var out = new HashMap<Long, Long>();
        jdbc.query("select invitation_id, group_id from invitation_group_member where invitation_id in (:ids)",
                Map.of("ids", invitationIds), rs -> { out.put(rs.getLong(1), rs.getLong(2)); });
        return out;
    }

    public boolean hasResult(long groupId) {
        return !withResult(List.of(groupId)).isEmpty();
    }

    /** 결과(그룹 밥약)가 저장된 그룹 id. */
    public Set<Long> withResult(Collection<Long> groupIds) {
        if (groupIds.isEmpty()) return Set.of();
        return new HashSet<>(jdbc.queryForList("select group_id from confirmed_invitation_group_meeting where group_id in (:ids)",
                Map.of("ids", groupIds), Long.class));
    }

    /** 결과 저장. 이미 있으면 그대로 둔다(같은 값 재전송 안전). 저장된 값을 돌려준다. */
    public Result recordResult(long groupId, LocalDateTime meetingAt, String location, String restaurant) {
        jdbc.update("insert ignore into confirmed_invitation_group_meeting(group_id, meeting_at, location, restaurant) "
                        + "values (:gid, :at, :loc, :rest)",
                new MapSqlParameterSource().addValue("gid", groupId).addValue("at", meetingAt)
                        .addValue("loc", location).addValue("rest", restaurant));
        return result(groupId).orElseThrow();
    }

    public Optional<Result> result(long groupId) {
        return jdbc.query("select meeting_at, location, restaurant, status from confirmed_invitation_group_meeting where group_id = :gid",
                Map.of("gid", groupId), (rs, n) -> new Result(time(rs, 1), rs.getString(2), rs.getString(3), rs.getString(4)))
                .stream().findFirst();
    }

    /** 그룹 밥약 취소(#441). 그룹 행을 잠근 뒤 부른다. reason: BY_MEMBER | TOO_FEW_MEMBERS. */
    public void cancelMeeting(long groupId, long by, String reason, LocalDateTime at) {
        jdbc.update("update confirmed_invitation_group_meeting set status = 'CANCELLED', cancelled_by = :by, cancel_reason = :reason, "
                        + "cancelled_at = :at where group_id = :gid and status = 'CONFIRMED'",
                new MapSqlParameterSource().addValue("gid", groupId).addValue("by", by).addValue("reason", reason).addValue("at", at));
    }

    /** 마이페이지 통계: viewer 가 명단에 있는 취소되지 않은 그룹 밥약 중 만날 시각이 [from, to) 인 것. */
    public long countVisibleBetween(long viewer, LocalDateTime from, LocalDateTime to) {
        Long n = jdbc.queryForObject("select count(*) from (" + ROSTER_GROUPS + ") x "
                        + "join confirmed_invitation_group_meeting c on c.group_id = x.id "
                        + "where c.status = 'CONFIRMED' and c.meeting_at >= :from and c.meeting_at < :to",
                new MapSqlParameterSource().addValue("viewer", viewer).addValue("from", from).addValue("to", to), Long.class);
        return n == null ? 0 : n;
    }

    /** 마감이 지났는데 아직 답 받는 중인 그룹. 정리 작업이 부른다. */
    public List<Long> openDue(LocalDateTime now, int limit) {
        return jdbc.queryForList("select id from invitation_group where status = 'OPEN' and expires_at <= :now order by id limit :limit",
                Map.of("now", now, "limit", limit), Long.class);
    }

    /**
     * viewer 가 보낸 그룹과 viewer 가 수락한 그룹의 id(열 이름 id, 파라미터 :viewer).
     * 그룹·결과 표를 처음부터 훑지 않도록 회원 색인(invitation_group.inviter_id, invitation.invitee_id)에서 시작한다.
     * OR + 상관 하위 쿼리로 쓰면 MySQL 이 결과 표 전체를 읽는다(Q-2). 공고 약속의 #410 과 같은 방식이다.
     * IN (union) 은 semijoin 이 안 되어 행마다 다시 돌므로 FROM 의 파생 표로만 쓴다.
     */
    private static final String ROSTER_GROUPS = involved("viewer", "'APPROVED'");

    /** member 가 보냈거나, member 가 받은 초대 상태가 invitationStatuses 인 그룹 id. */
    private static String involved(String param, String invitationStatuses) {
        return "select g.id from invitation_group g where g.inviter_id = :" + param
                + " union select gm.group_id from invitation i join invitation_group_member gm on gm.invitation_id = i.id"
                + " where i.invitee_id = :" + param + " and i.status in (" + invitationStatuses + ")";
    }

    /** 결과가 저장된 그룹 밥약 한 건. */
    public record Meeting(Group group, Result result) {}

    /** viewer 가 들어 있는(보낸 사람이거나 수락한) 그룹 밥약, 그룹 id 내림차순. groupId 가 있으면 그 그룹만. */
    public List<Meeting> visibleMeetings(long viewer, Long groupId) {
        return jdbc.query("select " + COLS + ", c.meeting_at, c.location, c.restaurant, c.status from (" + ROSTER_GROUPS + ") x "
                        + "join invitation_group g on g.id = x.id join confirmed_invitation_group_meeting c on c.group_id = g.id "
                        + "where (:gid is null or g.id = :gid) order by g.id desc",
                new MapSqlParameterSource().addValue("gid", groupId).addValue("viewer", viewer),
                (rs, n) -> new Meeting(group(rs, n), new Result(time(rs, 9), rs.getString(10), rs.getString(11), rs.getString(12))));
    }

    /** viewer 가 들어갈 수 있는(확정됐고 결과 전) 그룹 대기실. */
    public List<Long> openRooms(long viewer) {
        return jdbc.queryForList("select g.id from (" + ROSTER_GROUPS + ") x join invitation_group g on g.id = x.id "
                        + "where g.status = 'CONFIRMED' "
                        + "and not exists (select 1 from confirmed_invitation_group_meeting c where c.group_id = g.id) order by g.id desc",
                Map.of("viewer", viewer), Long.class);
    }

    /**
     * 두 회원이 같은 진행 중(답 받는 중·확정) 그룹에 수락자(또는 보낸 사람)로 들어 있는지. 알레르기 공개 범위에 쓴다.
     * 받은 사람끼리는 친구가 아닐 수 있어서, 둘 다 수락했을 때만 본다(보낸 사람의 선택만으로 건강정보가 열리지 않게, #399 리뷰 S3).
     * 보낸 사람과 받은 사람 사이는 1:1 초대 규칙(existsActiveBetween)이 이미 다룬다.
     */
    public boolean sameActiveGroup(long a, long b) {
        Integer n = jdbc.queryForObject("select count(*) from (" + involved("a", "'APPROVED'") + ") x "
                        + "join (" + involved("b", "'APPROVED'") + ") y on y.id = x.id "
                        + "join invitation_group g on g.id = x.id where g.status in ('OPEN','CONFIRMED')",
                Map.of("a", a, "b", b), Integer.class);
        return n != null && n > 0;
    }

    public List<Long> activeGroupsOf(long member) {
        return jdbc.queryForList("select g.id from (" + involved("m", "'PENDING','APPROVED'") + ") x "
                        + "join invitation_group g on g.id = x.id where g.status in ('OPEN','CONFIRMED') "
                        + "and not exists (select 1 from confirmed_invitation_group_meeting c where c.group_id = g.id) order by g.id",
                Map.of("m", member), Long.class);
    }

    private Optional<Group> one(String sql, Map<String, ?> args) {
        return jdbc.query(sql, args, GroupInvitationStore::group).stream().findFirst();
    }

    private static Group group(ResultSet rs, int n) throws SQLException {
        return new Group(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                time(rs, 6), time(rs, 7), time(rs, 8));
    }

    private static LocalDateTime time(ResultSet rs, int col) throws SQLException {
        return rs.getObject(col, LocalDateTime.class); // 벽시계 값 그대로(JVM 시간대 변환 없음)
    }
}
