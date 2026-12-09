package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.group.GroupInvitationStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 그룹 밥약 조회를 "내 그룹 id 먼저 구하기"로 바꾼 뒤에도(Q-2) 예전 쿼리(OR + 상관 하위 쿼리)와 같은 결과인지 본다.
 * 보낸 사람·받은 사람, 초대 상태(대기·수락·거절·취소), 그룹 상태(답 받는 중·확정·닫힘), 결과 유무·취소를 섞은 무작위 데이터에서
 * 회원마다 밥약 목록·대기실·기간 통계·진행 중 그룹, 회원 쌍마다 같은 진행 중 그룹 여부를 비교한다.
 */
class GroupInvitationScopeIT extends QaIntegrationSupport {
    @Autowired GroupInvitationStore store;

    private static final String APPROVED_MEMBER = "exists (select 1 from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
            + "where gm.group_id = g.id and i.invitee_id = ? and i.status = 'APPROVED')";

    @Test
    void sameAsCorrelatedQueries() {
        Random rnd = new Random(20261209);
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < 8; i++) ids.add(member("그룹범위" + i).getId());
        String[] groupStatus = {"OPEN", "CONFIRMED", "CONFIRMED", "CLOSED"};
        String[] invitationStatus = {"PENDING", "APPROVED", "APPROVED", "REJECTED", "CANCELLED"};
        LocalDateTime base = LocalDateTime.now().withNano(0);
        for (int k = 0; k < 60; k++) {
            long inviter = ids.get(rnd.nextInt(ids.size()));
            jdbc.update("insert into invitation_group(inviter_id, message, status, created_at, expires_at) values (?,?,?,?,?)",
                    inviter, "밥", groupStatus[rnd.nextInt(groupStatus.length)], Timestamp.valueOf(base), Timestamp.valueOf(base.plusHours(3)));
            long g = jdbc.queryForObject("select max(id) from invitation_group", Long.class);
            List<Long> others = new ArrayList<>(ids);
            others.remove(inviter);
            Collections.shuffle(others, rnd);
            for (long who : others.subList(0, 1 + rnd.nextInt(3))) {
                jdbc.update("insert into invitation(inviter_id,invitee_id,status,message,created_at,expires_at) values (?,?,?,?,?,?)",
                        inviter, who, invitationStatus[rnd.nextInt(invitationStatus.length)], "밥",
                        Timestamp.valueOf(base), Timestamp.valueOf(base.plusHours(3)));
                long inv = jdbc.queryForObject("select max(id) from invitation", Long.class);
                jdbc.update("insert into invitation_group_member(invitation_id, group_id) values (?, ?)", inv, g);
            }
            if (rnd.nextInt(3) > 0)
                jdbc.update("insert into confirmed_invitation_group_meeting(group_id, meeting_at, location, restaurant, status) values (?,?,?,?,?)",
                        g, Timestamp.valueOf(base.plusDays(rnd.nextInt(20) - 10)), "강남", "{}", rnd.nextInt(4) == 0 ? "CANCELLED" : "CONFIRMED");
        }
        LocalDateTime from = base.minusDays(5), to = base.plusDays(5);
        for (long v : ids) {
            List<Long> visible = jdbc.queryForList("select c.group_id from confirmed_invitation_group_meeting c join invitation_group g on g.id = c.group_id "
                    + "where (g.inviter_id = ? or " + APPROVED_MEMBER + ") order by c.group_id desc", Long.class, v, v);
            assertEquals(visible, store.visibleMeetings(v, null).stream().map(m -> m.group().id()).toList(), "visibleMeetings " + v);
            for (long one : visible)
                assertEquals(List.of(one), store.visibleMeetings(v, one).stream().map(m -> m.group().id()).toList(), "detail " + one);

            List<Long> rooms = jdbc.queryForList("select g.id from invitation_group g where g.status = 'CONFIRMED' "
                    + "and not exists (select 1 from confirmed_invitation_group_meeting c where c.group_id = g.id) "
                    + "and (g.inviter_id = ? or " + APPROVED_MEMBER + ") order by g.id desc", Long.class, v, v);
            assertEquals(rooms, store.openRooms(v), "openRooms " + v);

            Long count = jdbc.queryForObject("select count(*) from confirmed_invitation_group_meeting c join invitation_group g on g.id = c.group_id "
                    + "where c.status = 'CONFIRMED' and c.meeting_at >= ? and c.meeting_at < ? and (g.inviter_id = ? or " + APPROVED_MEMBER + ")",
                    Long.class, Timestamp.valueOf(from), Timestamp.valueOf(to), v, v);
            assertEquals(count, store.countVisibleBetween(v, from, to), "countVisibleBetween " + v);

            List<Long> active = jdbc.queryForList("select g.id from invitation_group g where g.status in ('OPEN','CONFIRMED') "
                    + "and not exists (select 1 from confirmed_invitation_group_meeting c where c.group_id = g.id) "
                    + "and (g.inviter_id = ? or exists (select 1 from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                    + "  where gm.group_id = g.id and i.invitee_id = ? and i.status in ('PENDING','APPROVED'))) order by g.id", Long.class, v, v);
            assertEquals(active, store.activeGroupsOf(v), "activeGroupsOf " + v);

            for (long w : ids) {
                Integer same = jdbc.queryForObject("select count(*) from invitation_group g where g.status in ('OPEN','CONFIRMED') "
                        + "and (g.inviter_id = ? or " + APPROVED_MEMBER + ") and (g.inviter_id = ? or " + APPROVED_MEMBER + ")",
                        Integer.class, v, v, w, w);
                assertEquals(same > 0, store.sameActiveGroup(v, w), "sameActiveGroup " + v + "," + w);
            }
        }
        // 명단 묶음 조회 == 그룹마다 따로
        var groups = jdbc.queryForList("select id from invitation_group where inviter_id in (" + String.join(",", ids.stream().map(String::valueOf).toList()) + ")", Long.class)
                .stream().map(id -> store.find(id).orElseThrow()).toList();
        var rosters = store.rosters(groups);
        for (var g : groups) {
            List<Long> one = new ArrayList<>();
            one.add(g.inviterId());
            one.addAll(jdbc.queryForList("select i.invitee_id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                    + "where gm.group_id = ? and i.status = 'APPROVED' order by i.id", Long.class, g.id()));
            assertEquals(one, rosters.get(g.id()), "roster " + g.id());
            assertEquals(jdbc.queryForObject("select count(*) from confirmed_invitation_group_meeting where group_id = ?", Integer.class, g.id()) > 0,
                    store.withResult(List.of(g.id())).contains(g.id()), "withResult " + g.id());
        }
    }
}
