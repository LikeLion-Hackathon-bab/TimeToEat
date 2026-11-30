package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.application.port.in.usecase.InvitationUseCase;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.invitation.group.GroupInvitationService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.domain.plans.meeting.CompletedMeetingCounter;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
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
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #441: 그룹 초대 밥약 취소·빠지기·참석 확인. 1:1·공고 밥약(#331, #345)과 같은 규칙. */
@AutoConfigureMockMvc
@TestPropertySource(properties = "notification.reminder.scheduler.enabled=false")
class GroupMeetingCancelAttendanceIT extends QaIntegrationSupport {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired MockMvc mvc;
    @Autowired InvitationUseCase invitations;
    @Autowired GroupInvitationService groups;
    @Autowired NotificationTriggerRecorder recorder;
    @Autowired CompletedMeetingCounter counter;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static LocalDateTime seoulNow() { return LocalDateTime.now(SEOUL); }

    private long invitationOf(long groupId, MemberEntity who) {
        return jdbc.queryForObject("select i.id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id=? and i.invitee_id=?", Long.class, groupId, who.getId());
    }

    /** 보낸 사람 a 와 수락한 친구들로 확정되고 결과까지 저장된 그룹 밥약. */
    private long meeting(LocalDateTime meetingAt, MemberEntity a, MemberEntity... accepted) {
        for (var m : accepted) befriend(a, m);
        var extra = member("안받음");
        befriend(a, extra);
        var ids = new java.util.ArrayList<Long>();
        for (var m : accepted) ids.add(m.getId());
        ids.add(extra.getId());
        long g = groups.send(new MemberId(a.getId()), ids, "다 같이", null);
        for (var m : accepted)
            invitations.acceptInvitation(new MemberId(m.getId()), new InvitationId(invitationOf(g, m)));
        groups.confirm(a.getId(), g);
        jdbc.update("insert into confirmed_invitation_group_meeting(group_id, meeting_at, location, restaurant) values (?, ?, '강남역', '초밥집')",
                g, meetingAt);
        return g;
    }

    private ResultActions call(String action, long g, MemberEntity who) throws Exception {
        return mvc.perform(post("/api/v1/meetings/invitation-groups/" + g + "/" + action).with(as(who.getId())));
    }

    private ResultActions attend(long g, MemberEntity who, boolean attended) throws Exception {
        return mvc.perform(post("/api/v1/meetings/invitation-groups/" + g + "/attendance").with(as(who.getId()))
                .contentType(MediaType.APPLICATION_JSON).content("{\"attended\":" + attended + "}"));
    }

    private String meetingStatus(long g) {
        return jdbc.queryForObject("select status from confirmed_invitation_group_meeting where group_id=?", String.class, g);
    }

    private List<Map<String, Object>> await(long receiver, String type, int count) throws InterruptedException {
        List<Map<String, Object>> rows = List.of();
        for (int i = 0; i < 50 && rows.size() < count; i++) {
            rows = jdbc.queryForList("select title, body, url from notification where receiver_id=? and type=? order by id desc", receiver, type);
            Thread.sleep(100);
        }
        return rows;
    }

    @Test
    void onlyTheInviterCancelsAndEveryoneElseIsTold() throws Exception {
        var a = member("가"); var b = member("나"); var c = member("다");
        long g = meeting(seoulNow().plusDays(1), a, b, c);
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(a.getId())))
                .andExpect(jsonPath("$.data.canCancel").value(true)).andExpect(jsonPath("$.data.canLeave").value(false));
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(b.getId())))
                .andExpect(jsonPath("$.data.canCancel").value(false)).andExpect(jsonPath("$.data.canLeave").value(true));

        call("cancel", g, b).andExpect(status().isForbidden());
        call("cancel", g, a).andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("CANCELLED"));
        call("cancel", g, a).andExpect(status().isOk()); // 재전송 안전
        assertEquals("CANCELLED", meetingStatus(g));
        for (var who : List.of(b, c)) {
            var n = await(who.getId(), "MEETING_CANCELLED", 1);
            assertEquals(1, n.size(), "취소 알림");
            assertEquals("/meeting?type=INVITATION_GROUP&id=" + g, n.get(0).get("url"));
        }
        assertTrue(await(a.getId(), "MEETING_CANCELLED", 1).isEmpty(), "취소한 사람에게는 안 감");
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(b.getId())))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.canLeave").value(false))
                .andExpect(jsonPath("$.data.isCompleted").value(true));
        mvc.perform(get("/api/v1/invitations/groups/" + g).with(as(b.getId())))
                .andExpect(jsonPath("$.data.meetingCancelled").value(true));
        call("leave", g, b).andExpect(status().isConflict());
    }

    @Test
    void friendLeavesAndLastLeaverCancels() throws Exception {
        var a = member("가"); var b = member("나"); var c = member("다");
        long g = meeting(seoulNow().plusDays(1), a, b, c);
        call("leave", g, a).andExpect(status().isConflict()); // 보낸 사람은 빠질 수 없다
        call("leave", g, b).andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("LEFT"));
        assertEquals("CONFIRMED", meetingStatus(g));
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(b.getId()))).andExpect(status().isNotFound());
        call("leave", g, b).andExpect(status().isNotFound()); // 이미 빠짐
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(a.getId())))
                .andExpect(jsonPath("$.data.participants.length()").value(2));
        var left = await(a.getId(), "MEETING_LEFT", 1);
        assertEquals(1, left.size());
        assertTrue(left.get(0).get("body").toString().contains("지금 2명"), left.get(0).get("body").toString());

        call("leave", g, c).andExpect(status().isOk()).andExpect(jsonPath("$.data.outcome").value("LEFT_AND_CANCELLED"));
        assertEquals("CANCELLED", meetingStatus(g));
        assertEquals("TOO_FEW_MEMBERS", jdbc.queryForObject("select cancel_reason from confirmed_invitation_group_meeting where group_id=?", String.class, g));
        assertTrue(await(a.getId(), "MEETING_CANCELLED", 1).get(0).get("body").toString().contains("참여자가 모두 빠져"));
    }

    @Test
    void resultResentAfterCancelIsRefused() throws Exception {
        var a = member("가"); var b = member("나");
        long g = meeting(seoulNow().plusDays(1), a, b);
        String when = jdbc.queryForObject("select meeting_at from confirmed_invitation_group_meeting where group_id=?", LocalDateTime.class, g)
                .atZone(SEOUL).toOffsetDateTime().toString();
        call("cancel", g, a).andExpect(status().isOk());
        mvc.perform(post("/api/v1/meetings/invitation-groups/" + g + "/result").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Room-Key", ROOM_KEY)
                        .content("{\"meetingAt\":\"" + when + "\",\"location\":\"강남역\",\"restaurant\":\"초밥집\"}"))
                .andExpect(status().isConflict());
        assertEquals("CANCELLED", meetingStatus(g));
    }

    @Test
    void leaverIsOutOfRemindersAttendanceAndSentList() throws Exception {
        var a = member("가"); var b = member("나"); var c = member("다");
        long g = meeting(seoulNow().plusMinutes(20), a, b, c);
        call("leave", g, b).andExpect(status().isOk());
        mvc.perform(get("/api/v1/invitations/sent").with(as(a.getId())))
                .andExpect(jsonPath("$.data[?(@.inviteeId == " + b.getId() + ")].hasMeeting").value(false))
                .andExpect(jsonPath("$.data[?(@.inviteeId == " + c.getId() + ")].hasMeeting").value(true));
        recorder.remindUpcoming();
        assertEquals(1, await(c.getId(), "MEETING_REMINDER", 1).size());
        assertTrue(await(b.getId(), "MEETING_REMINDER", 1).isEmpty(), "빠진 친구에게는 리마인더 없음");
        jdbc.update("update confirmed_invitation_group_meeting set meeting_at=? where group_id=?", seoulNow().minusMinutes(5), g);
        attend(g, b, true).andExpect(status().isNotFound());
        attend(g, a, true).andExpect(status().isOk());
        attend(g, c, true).andExpect(status().isOk()).andExpect(jsonPath("$.data.attendedCount").value(2));
    }

    @Test
    void pastMeetingsCannotBeCancelledOrLeft() throws Exception {
        var a = member("가"); var b = member("나");
        long g = meeting(seoulNow().minusMinutes(5), a, b);
        call("cancel", g, a).andExpect(status().isConflict());
        call("leave", g, b).andExpect(status().isConflict());
        var outsider = member("남");
        call("cancel", g, outsider).andExpect(status().isNotFound());
    }

    @Test
    void attendanceCompletesWithTwoAndOnlyTheRosterCanAnswer() throws Exception {
        var a = member("가"); var b = member("나"); var c = member("다");
        long g = meeting(seoulNow().minusHours(1), a, b, c);
        var outsider = member("남");
        attend(g, outsider, true).andExpect(status().isNotFound());
        attend(g, a, true).andExpect(status().isOk()).andExpect(jsonPath("$.data.completion").value("COMPLETION_PENDING"));
        attend(g, b, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completion").value("COMPLETED")).andExpect(jsonPath("$.data.attendedCount").value(2));
        attend(g, c, false).andExpect(status().isOk()).andExpect(jsonPath("$.data.myAttendance").value("ABSENT"));
        mvc.perform(get("/api/v1/meetings/invitation-groups/" + g).with(as(c.getId())))
                .andExpect(jsonPath("$.data.myAttendance").value("ABSENT"))
                .andExpect(jsonPath("$.data.attendedCount").value(2))
                .andExpect(jsonPath("$.data.completion").value("COMPLETED"));
        assertEquals(3, jdbc.queryForObject("select count(*) from meeting_attendance where kind='INVITATION_GROUP' and meeting_id=?", Integer.class, g));
        // 마이페이지 통계에도 그룹 밥약이 들어간다
        assertEquals(1, counter.count(a.getId(), seoulNow().minusDays(1), seoulNow()));
    }

    @Test
    void attendanceRulesFollowTheWindowAndCancellation() throws Exception {
        var a = member("가"); var b = member("나");
        long upcoming = meeting(seoulNow().plusHours(1), a, b);
        attend(upcoming, a, true).andExpect(status().isConflict());
        call("cancel", upcoming, a).andExpect(status().isOk());
        jdbc.update("update confirmed_invitation_group_meeting set meeting_at=? where group_id=?", seoulNow().minusMinutes(1), upcoming);
        attend(upcoming, a, true).andExpect(status().isConflict()); // 취소된 약속
        assertEquals(0, counter.count(a.getId(), seoulNow().minusDays(1), seoulNow()), "취소된 약속은 세지 않음");

        var c = member("다"); var d = member("라");
        long old = meeting(seoulNow().minusHours(25), c, d);
        attend(old, c, true).andExpect(status().isConflict()); // 24시간 지남
    }

    @Test
    void cancelledGroupMeetingsAreNotReminded() throws Exception {
        var a = member("가"); var b = member("나");
        long kept = meeting(seoulNow().plusMinutes(20), a, b);
        var c = member("다"); var d = member("라");
        long cancelled = meeting(seoulNow().plusMinutes(20), c, d);
        call("cancel", cancelled, c).andExpect(status().isOk());
        recorder.remindUpcoming();
        assertEquals(1, await(b.getId(), "MEETING_REMINDER", 1).size());
        assertTrue(await(d.getId(), "MEETING_REMINDER", 1).isEmpty());
        assertTrue(kept > 0);
    }

    /** 취소와 빠지기가 동시에 와도 그룹 행 잠금으로 한 결과만 남는다. */
    @Test
    void cancelAndLeaveAtOnceEndCancelled() throws Exception {
        var a = member("가"); var b = member("나"); var c = member("다");
        long g = meeting(seoulNow().plusDays(1), a, b, c);
        var start = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(3);
        try {
            var fs = List.of(
                    pool.submit(() -> { start.await(); return call("cancel", g, a).andReturn().getResponse().getStatus(); }),
                    pool.submit(() -> { start.await(); return call("leave", g, b).andReturn().getResponse().getStatus(); }),
                    pool.submit(() -> { start.await(); return call("leave", g, c).andReturn().getResponse().getStatus(); }));
            start.countDown();
            for (var f : fs) assertTrue(List.of(200, 409).contains(f.get(20, TimeUnit.SECONDS)));
        } finally { pool.shutdownNow(); }
        assertEquals("CANCELLED", meetingStatus(g));
        Thread.sleep(1500);
        for (var who : List.of(a, b, c))
            assertTrue(jdbc.queryForObject("select count(*) from notification where receiver_id=? and type='MEETING_CANCELLED'",
                    Integer.class, who.getId()) <= 1, "취소 알림은 사람마다 한 번까지");
    }

    /** 운영(ddl-auto=validate)용 db/invitation_group_meeting_cancel.sql 이 엔티티 열과 같은 모양이고 다시 실행해도 된다. */
    @Test
    void migrationMatchesTheEntityColumns() throws Exception {
        var cols = jdbc.queryForList("select column_name name, data_type type, character_maximum_length len, is_nullable nul, column_default def"
                + " from information_schema.columns where table_schema = database() and table_name = 'confirmed_invitation_group_meeting'"
                + " and column_name in ('status','cancelled_at','cancelled_by','cancel_reason')");
        assertEquals(4, cols.size());
        var byName = new java.util.HashMap<String, Map<String, Object>>();
        for (var c : cols) byName.put(c.get("name").toString(), c);
        assertEquals("varchar", byName.get("status").get("type").toString().toLowerCase());
        assertEquals(16L, ((Number) byName.get("status").get("len")).longValue());
        assertEquals("NO", byName.get("status").get("nul"));
        assertEquals("CONFIRMED", byName.get("status").get("def").toString().replace("'", ""));
        assertEquals("datetime", byName.get("cancelled_at").get("type").toString().toLowerCase());
        assertEquals("bigint", byName.get("cancelled_by").get("type").toString().toLowerCase());
        assertEquals(16L, ((Number) byName.get("cancel_reason").get("len")).longValue());
        String sql = Files.readString(Path.of("db/invitation_group_meeting_cancel.sql"));
        for (String stmt : sql.replaceAll("(?m)^--.*$", "").split(";"))
            if (!stmt.isBlank()) jdbc.execute(stmt.trim());
        // 열이 없던 표에도 붙는지: 같은 모양의 빈 표를 만들어 이름만 바꿔 돌린다
        jdbc.execute("drop table if exists cigm_mig");
        jdbc.execute("create table cigm_mig (group_id bigint not null primary key, meeting_at datetime(6) not null, "
                + "location varchar(255) not null, restaurant varchar(255) not null)");
        for (String stmt : sql.replace("confirmed_invitation_group_meeting", "cigm_mig").replaceAll("(?m)^--.*$", "").split(";"))
            if (!stmt.isBlank()) jdbc.execute(stmt.trim());
        assertEquals(4, jdbc.queryForObject("select count(*) from information_schema.columns where table_schema = database() "
                + "and table_name = 'cigm_mig' and column_name in ('status','cancelled_at','cancelled_by','cancel_reason')", Integer.class));
        jdbc.execute("drop table cigm_mig");
    }
}
