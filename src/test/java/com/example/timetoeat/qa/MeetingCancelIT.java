package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationEntity;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 확정된 밥약 취소와 참가 철회(#331, E2E-18 5단계). */
@AutoConfigureMockMvc
@TestPropertySource(properties = "notification.reminder.scheduler.enabled=false")
class MeetingCancelIT extends QaIntegrationSupport {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("M월 d일 HH:mm");

    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired InvitationRepository invitations;
    @Autowired NotificationTriggerRecorder recorder;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static LocalDateTime seoulNow() { return LocalDateTime.now(SEOUL); }

    /** 올린 사람 + 참여자들로 확정된 공고 밥약. */
    private PostEntity confirmed(MemberEntity owner, LocalDateTime meetingAt, MemberEntity... joined) {
        var p = savePost(owner, joined.length, Status.CLOSED, seoulNow().minusMinutes(5), meetingAt);
        for (var m : joined) participations.save(new ParticipationEntity(p, m));
        jdbc.update("insert into confirmed_meeting(post_id, restaurant) values (?, '국밥집')", p.getId());
        return p;
    }

    private long confirmedInvitation(MemberEntity inviter, MemberEntity invitee, LocalDateTime meetingAt) {
        long id = invitations.save(new InvitationEntity(null, inviter, invitee, "밥", InvitationStatus.APPROVED, LocalDateTime.now())).getId();
        jdbc.update("insert into confirmed_invitation_meeting(invitation_id, meeting_at, location, restaurant) values (?, ?, '역삼역', '초밥집')",
                id, meetingAt);
        return id;
    }

    private ResultActions call(String path, MemberEntity who) throws Exception {
        return mvc.perform(post(path).with(as(who.getId())));
    }

    private String meetingStatus(long postId) {
        return jdbc.queryForObject("select status from confirmed_meeting where post_id=?", String.class, postId);
    }

    private List<Map<String, Object>> rows(long receiver, String type) {
        return jdbc.queryForList("select title, body, url from notification where receiver_id=? and type=? order by id desc", receiver, type);
    }

    private List<Map<String, Object>> await(long receiver, String type, int count) throws InterruptedException {
        List<Map<String, Object>> rows = List.of();
        for (int i = 0; i < 50 && rows.size() < count; i++) { rows = rows(receiver, type); Thread.sleep(100); }
        Thread.sleep(300);
        rows = rows(receiver, type);
        assertEquals(count, rows.size(), type + " for " + receiver + ": " + rows);
        return rows;
    }

    @Test
    void ownerCancelsAndEveryoneElseIsTold() throws Exception {
        var owner = member("모집자"); var a = member("가람"); var b = member("나래"); var stranger = member("남");
        var at = seoulNow().plusDays(1).withSecond(0).withNano(0);
        var p = confirmed(owner, at, a, b);
        String path = "/api/v1/meetings/" + p.getId();

        mvc.perform(get(path).with(as(owner.getId())))
                .andExpect(jsonPath("$.data.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.canCancel").value(true)).andExpect(jsonPath("$.data.canLeave").value(false));
        mvc.perform(get(path).with(as(a.getId())))
                .andExpect(jsonPath("$.data.canCancel").value(false)).andExpect(jsonPath("$.data.canLeave").value(true));

        call(path + "/cancel", a).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("공고를 올린 사람만 약속을 취소할 수 있어요."));
        call(path + "/cancel", stranger).andExpect(status().isNotFound());
        assertEquals("CONFIRMED", meetingStatus(p.getId()));

        call(path + "/cancel", owner).andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("CANCELLED"));
        call(path + "/cancel", owner).andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("CANCELLED")); // 재전송 안전
        var row = jdbc.queryForMap("select status, cancelled_by, cancel_reason, cancelled_at from confirmed_meeting where post_id=?", p.getId());
        assertEquals("CANCELLED", row.get("status"));
        assertEquals(owner.getId(), ((Number) row.get("cancelled_by")).longValue());
        assertEquals("BY_MEMBER", row.get("cancel_reason"));
        assertNotNull(row.get("cancelled_at"));
        assertEquals(2, participationRows(p.getId()), "취소는 참가 기록을 지우지 않는다");

        // 목록·상세에 '취소됨'으로 남고, 지난 밥약으로 옮겨지며 버튼은 없다
        for (var who : List.of(owner, a, b))
            mvc.perform(get("/api/v1/meetings").with(as(who.getId())))
                    .andExpect(jsonPath("$.data[0].id").value(p.getId()))
                    .andExpect(jsonPath("$.data[0].status").value("CANCELLED"))
                    .andExpect(jsonPath("$.data[0].isCompleted").value(true))
                    .andExpect(jsonPath("$.data[0].canCancel").value(false))
                    .andExpect(jsonPath("$.data[0].canLeave").value(false));

        call(path + "/leave", a).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("이미 취소된 약속이에요."));

        for (var who : List.of(a, b)) {
            var n = await(who.getId(), "MEETING_CANCELLED", 1).get(0);
            assertEquals("식사 약속이 취소됐어요", n.get("title"));
            assertEquals("모집자님이 " + at.format(WHEN) + " 국밥집 약속을 취소했어요.", n.get("body"));
            assertEquals("/meeting?type=ANNOUNCEMENT&id=" + p.getId(), n.get("url"));
        }
        assertEquals(0, rows(owner.getId(), "MEETING_CANCELLED").size(), "취소한 사람에게는 보내지 않는다");
    }

    @Test
    void participantLeavesAndLastOneOutCancels() throws Exception {
        var owner = member("모집자"); var a = member("가람"); var b = member("나래");
        var at = seoulNow().plusDays(1).withSecond(0).withNano(0);
        var p = confirmed(owner, at, a, b);
        String path = "/api/v1/meetings/" + p.getId();

        call(path + "/leave", owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("공고를 올린 사람은 빠질 수 없어요. 약속을 취소해 주세요."));

        call(path + "/leave", a).andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("LEFT"));
        assertEquals("CONFIRMED", meetingStatus(p.getId()));
        mvc.perform(get(path).with(as(a.getId()))).andExpect(status().isNotFound()); // 빠진 사람에게는 더 보이지 않는다
        mvc.perform(get("/api/v1/meetings").with(as(a.getId()))).andExpect(jsonPath("$.data.length()").value(0));
        call(path + "/leave", a).andExpect(status().isNotFound());
        mvc.perform(get(path).with(as(owner.getId()))).andExpect(jsonPath("$.data.participants.length()").value(2));
        for (var who : List.of(owner, b)) {
            var n = await(who.getId(), "MEETING_LEFT", 1).get(0);
            assertEquals("참가자가 약속에서 빠졌어요", n.get("title"));
            assertEquals("가람님이 " + at.format(WHEN) + " 국밥집 약속에서 빠졌어요. 지금 2명이에요.", n.get("body"));
        }
        assertEquals(0, rows(a.getId(), "MEETING_LEFT").size());

        call(path + "/leave", b).andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("LEFT_AND_CANCELLED"));
        assertEquals("CANCELLED", meetingStatus(p.getId()));
        assertEquals("TOO_FEW_MEMBERS", jdbc.queryForObject("select cancel_reason from confirmed_meeting where post_id=?", String.class, p.getId()));
        var n = await(owner.getId(), "MEETING_CANCELLED", 1).get(0);
        assertEquals("참여자가 모두 빠져 " + at.format(WHEN) + " 국밥집 약속이 취소됐어요.", n.get("body"));
        assertEquals(0, rows(b.getId(), "MEETING_CANCELLED").size());
    }

    @Test
    void pastMeetingCannotBeCancelledOrLeft() throws Exception {
        var owner = member("모집자"); var a = member("가람"); var b = member("나래");
        var p = confirmed(owner, seoulNow().minusMinutes(1), a, b);
        String path = "/api/v1/meetings/" + p.getId();
        call(path + "/cancel", owner).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("이미 지난 약속은 취소하거나 빠질 수 없어요."));
        call(path + "/leave", a).andExpect(status().isConflict());
        assertEquals("CONFIRMED", meetingStatus(p.getId()));
        assertEquals(2, participationRows(p.getId()));
        mvc.perform(get(path).with(as(owner.getId())))
                .andExpect(jsonPath("$.data.canCancel").value(false)).andExpect(jsonPath("$.data.canLeave").value(false));

        long inv = confirmedInvitation(owner, a, seoulNow().minusMinutes(1));
        call("/api/v1/meetings/invitations/" + inv + "/cancel", a).andExpect(status().isConflict());
    }

    @Test
    void notConfirmedYetIsNotFound() throws Exception {
        var owner = member("모집자"); var a = member("가람");
        var p = savePost(owner, 1, Status.CLOSED, seoulNow().minusMinutes(5), seoulNow().plusDays(1));
        participations.save(new ParticipationEntity(p, a));
        call("/api/v1/meetings/" + p.getId() + "/cancel", owner).andExpect(status().isNotFound());
        call("/api/v1/meetings/" + p.getId() + "/leave", a).andExpect(status().isNotFound());
        call("/api/v1/meetings/987654321/cancel", owner).andExpect(status().isNotFound());
        assertEquals(1, participationRows(p.getId()));
    }

    @Test
    void eitherSideCancelsAnInvitationMeeting() throws Exception {
        var inviter = member("보낸이"); var invitee = member("받은이"); var stranger = member("남");
        var at = seoulNow().plusDays(2).withSecond(0).withNano(0);
        long id = confirmedInvitation(inviter, invitee, at);
        String path = "/api/v1/meetings/invitations/" + id;
        mvc.perform(get(path).with(as(invitee.getId())))
                .andExpect(jsonPath("$.data.canCancel").value(true)).andExpect(jsonPath("$.data.canLeave").value(false));
        call(path + "/cancel", stranger).andExpect(status().isNotFound());
        call(path + "/cancel", invitee).andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("CANCELLED"));
        call(path + "/cancel", inviter).andExpect(status().isOk()); // 이미 취소됨: 같은 결과
        mvc.perform(get(path).with(as(inviter.getId())))
                .andExpect(jsonPath("$.data.status").value("CANCELLED")).andExpect(jsonPath("$.data.isCompleted").value(true));
        var n = await(inviter.getId(), "MEETING_CANCELLED", 1).get(0);
        assertEquals("받은이님이 " + at.format(WHEN) + " 초밥집 약속을 취소했어요.", n.get("body"));
        assertEquals("/meeting?type=INVITATION&id=" + id, n.get("url"));
        assertEquals(0, rows(invitee.getId(), "MEETING_CANCELLED").size());

        // 늦게 온 같은 결과로 다시 살아나지 않는다
        mvc.perform(post(path + "/result").header("X-Room-Key", ROOM_KEY).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"meetingAt\":\"" + at.atZone(SEOUL).toOffsetDateTime() + "\",\"location\":\"역삼역\",\"restaurant\":\"초밥집\"}"))
                .andExpect(status().isConflict());
        assertEquals("CANCELLED", jdbc.queryForObject("select status from confirmed_invitation_meeting where invitation_id=?", String.class, id));
    }

    @Test
    void lateResultDoesNotReviveACancelledAnnouncement() throws Exception {
        var owner = member("모집자"); var a = member("가람");
        var p = confirmed(owner, seoulNow().plusDays(1), a);
        call("/api/v1/meetings/" + p.getId() + "/cancel", owner).andExpect(status().isOk());
        mvc.perform(post("/api/v1/meetings/" + p.getId() + "/result").header("X-Room-Key", ROOM_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"국밥집\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("취소된 밥약입니다."));
        assertEquals("CANCELLED", meetingStatus(p.getId()));
    }

    /** 리마인더는 취소된 약속과 빠진 사람에게 가지 않는다(예약을 따로 지우지 않아도 발송 때 다시 읽는다). */
    @Test
    void remindersSkipCancelledMeetingsAndPeopleWhoLeft() throws Exception {
        var owner = member("모집자"); var a = member("가람"); var b = member("나래");
        var soon = seoulNow().plusMinutes(20);
        var cancelled = confirmed(owner, soon, a);
        var kept = confirmed(owner, soon.plusMinutes(1), a, b);
        long inv = confirmedInvitation(owner, b, soon.plusMinutes(2));
        call("/api/v1/meetings/" + cancelled.getId() + "/cancel", owner).andExpect(status().isOk());
        call("/api/v1/meetings/" + kept.getId() + "/leave", a).andExpect(status().isOk());
        call("/api/v1/meetings/invitations/" + inv + "/cancel", b).andExpect(status().isOk());

        recorder.remindUpcoming();
        for (var who : List.of(owner, b)) {
            var n = await(who.getId(), "MEETING_REMINDER", 1).get(0);
            assertEquals("/meeting?type=ANNOUNCEMENT&id=" + kept.getId(), n.get("url"));
        }
        assertEquals(0, rows(a.getId(), "MEETING_REMINDER").size());
    }

    /** 확정 알림이 커밋 뒤 늦게 만들어지는 사이 취소되면 확정 알림은 가지 않는다. */
    @Test
    void lateConfirmedNotificationSkipsACancelledMeeting() throws Exception {
        var owner = member("모집자"); var a = member("가람");
        var p = confirmed(owner, seoulNow().plusDays(1), a);
        long inv = confirmedInvitation(owner, a, seoulNow().plusDays(1));
        call("/api/v1/meetings/" + p.getId() + "/cancel", owner).andExpect(status().isOk());
        call("/api/v1/meetings/invitations/" + inv + "/cancel", a).andExpect(status().isOk());
        recorder.onConfirmed(new com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed(
                com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind.ANNOUNCEMENT, p.getId()));
        recorder.onConfirmed(new com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingConfirmed(
                com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind.INVITATION, inv));
        for (var who : List.of(owner, a)) assertEquals(0, rows(who.getId(), "MEETING_CONFIRMED").size());
        await(a.getId(), "MEETING_CANCELLED", 1);
        await(owner.getId(), "MEETING_CANCELLED", 1);
    }

    /** 두 사람이 동시에 빠져도 혼자 남음 판정은 한 번이다(공고 행 잠금). */
    @RepeatedTest(3)
    void concurrentLeavesCancelExactlyOnce() throws Exception {
        var owner = member("모집자"); var a = member("가람"); var b = member("나래");
        var p = confirmed(owner, seoulNow().plusDays(1), a, b);
        var pool = Executors.newFixedThreadPool(2);
        var start = new CountDownLatch(1);
        var outcomes = new ArrayList<Future<String>>();
        for (var who : List.of(a, b))
            outcomes.add(pool.submit(() -> {
                start.await();
                return mvc.perform(post("/api/v1/meetings/" + p.getId() + "/leave").with(as(who.getId())))
                        .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            }));
        start.countDown();
        var bodies = new ArrayList<String>();
        for (var f : outcomes) bodies.add(f.get(20, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(1, bodies.stream().filter(s -> s.contains("\"LEFT_AND_CANCELLED\"")).count(), bodies.toString());
        assertEquals(1, bodies.stream().filter(s -> s.contains("\"LEFT\"")).count(), bodies.toString());
        assertEquals("CANCELLED", meetingStatus(p.getId()));
        assertEquals(0, participationRows(p.getId()));
    }

    /** 운영(ddl-auto=validate)용 db/meeting_cancel.sql 이 Hibernate가 만드는 열과 같은 모양이고 다시 실행해도 된다. */
    @Test
    void migrationMatchesTheEntityColumns() throws Exception {
        for (String table : List.of("confirmed_meeting", "confirmed_invitation_meeting")) {
            var cols = jdbc.queryForList("select column_name name, data_type type, character_maximum_length len, is_nullable nul, column_default def"
                    + " from information_schema.columns where table_schema = database() and table_name = ?"
                    + " and column_name in ('status','cancelled_at','cancelled_by','cancel_reason') order by column_name", table);
            assertEquals(4, cols.size(), table);
            var byName = new java.util.HashMap<String, Map<String, Object>>();
            for (var c : cols) byName.put(c.get("name").toString(), c);
            assertEquals("varchar", byName.get("status").get("type").toString().toLowerCase());
            assertEquals(16L, ((Number) byName.get("status").get("len")).longValue());
            assertEquals("NO", byName.get("status").get("nul"));
            assertEquals("CONFIRMED", byName.get("status").get("def").toString().replace("'", ""));
            assertEquals("datetime", byName.get("cancelled_at").get("type").toString().toLowerCase());
            assertEquals("bigint", byName.get("cancelled_by").get("type").toString().toLowerCase());
            assertEquals("varchar", byName.get("cancel_reason").get("type").toString().toLowerCase());
            assertEquals(16L, ((Number) byName.get("cancel_reason").get("len")).longValue());
        }
        String sql = Files.readString(Path.of("db/meeting_cancel.sql"));
        for (String stmt : sql.replaceAll("(?m)^--.*$", "").split(";"))
            if (!stmt.isBlank()) jdbc.execute(stmt.trim());
        assertTrue(sql.contains("ADD COLUMN status VARCHAR(16) NOT NULL DEFAULT ''CONFIRMED''"));
    }
}
