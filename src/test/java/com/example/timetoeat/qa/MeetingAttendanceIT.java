package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationEntity;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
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
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 약속 참석 확인과 완료 처리(#345, E2E-18 3단계·E01·E02, E2E-31 4단계·E03, TC-D084·D085). */
@AutoConfigureMockMvc
@TestPropertySource(properties = "notification.reminder.scheduler.enabled=false")
class MeetingAttendanceIT extends QaIntegrationSupport {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired InvitationRepository invitations;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static LocalDateTime seoulNow() { return LocalDateTime.now(SEOUL); }

    private PostEntity confirmed(MemberEntity owner, LocalDateTime meetingAt, MemberEntity... joined) {
        var p = savePost(owner, joined.length, Status.CLOSED, meetingAt.minusHours(1), meetingAt);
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

    private ResultActions attend(String path, MemberEntity who, String body) throws Exception {
        return mvc.perform(post(path + "/attendance").with(as(who.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private ResultActions attend(String path, MemberEntity who, boolean attended) throws Exception {
        return attend(path, who, "{\"attended\":" + attended + "}");
    }

    private int rows(String kind, long id) {
        return jdbc.queryForObject("select count(*) from meeting_attendance where kind=? and meeting_id=?", Integer.class, kind, id);
    }

    /** E2E-18 3단계, TC-D085: A/B 확인, J 미응답 → A/B만 인정, 완료. J는 노쇼가 아니라 확인 안 함. */
    @Test
    void twoOfThreeConfirmCompletesAndTheThirdStaysUnconfirmed() throws Exception {
        var a = member("가람"); var b = member("나래"); var j = member("지우");
        var p = confirmed(a, seoulNow().minusHours(1), b, j);
        String path = "/api/v1/meetings/" + p.getId();

        // TC-D084, E01: 시간만 지나고 아무도 확인 안 함 → 확인 기다림
        mvc.perform(get(path).with(as(a.getId())))
                .andExpect(jsonPath("$.data.completion").value("COMPLETION_PENDING"))
                .andExpect(jsonPath("$.data.canConfirmAttendance").value(true))
                .andExpect(jsonPath("$.data.attendedCount").value(0))
                .andExpect(jsonPath("$.data.myAttendance").value(nullValue()))
                .andExpect(jsonPath("$.data.participants[0].attended").value(false))
                .andExpect(jsonPath("$.data.attendanceDeadline").exists());

        attend(path, a, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("참석을 확인했어요."))
                .andExpect(jsonPath("$.data.myAttendance").value("ATTENDED"))
                .andExpect(jsonPath("$.data.completion").value("COMPLETION_PENDING"))
                .andExpect(jsonPath("$.data.attendedCount").value(1));
        attend(path, b, true).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.completion").value("COMPLETED"))
                .andExpect(jsonPath("$.data.attendedCount").value(2));
        attend(path, a, true).andExpect(status().isOk()); // 재전송
        assertEquals(2, rows("ANNOUNCEMENT", p.getId()), "같은 사람은 한 줄");

        mvc.perform(get(path).with(as(j.getId())))
                .andExpect(jsonPath("$.data.completion").value("COMPLETED"))
                .andExpect(jsonPath("$.data.myAttendance").value(nullValue()))
                .andExpect(jsonPath("$.data.canConfirmAttendance").value(true)) // 기간 안이면 J도 늦게 남길 수 있다
                .andExpect(jsonPath("$.data.participants[0].attended").value(true))
                .andExpect(jsonPath("$.data.participants[1].attended").value(true))
                .andExpect(jsonPath("$.data.participants[2].attended").value(false));
        mvc.perform(get("/api/v1/meetings").with(as(b.getId())))
                .andExpect(jsonPath("$.data[0].completion").value("COMPLETED"))
                .andExpect(jsonPath("$.data[0].myAttendance").value("ATTENDED"));
        // 완료된 약속은 취소·빠지기 불가(E2E-18-E04)
        mvc.perform(post(path + "/cancel").with(as(a.getId()))).andExpect(status().isConflict());
        mvc.perform(post(path + "/leave").with(as(j.getId()))).andExpect(status().isConflict());
    }

    /** E2E-18-E02, E2E-31-E03: 남의 참석은 확인할 수 없다. 대상 회원을 본문에 넣어도 내 기록만 바뀐다. */
    @Test
    void onlyMyOwnAttendanceCanBeRecorded() throws Exception {
        var a = member("가람"); var b = member("나래"); var stranger = member("남");
        var p = confirmed(a, seoulNow().minusMinutes(10), b);
        String path = "/api/v1/meetings/" + p.getId();

        attend(path, a, "{\"attended\":true,\"memberId\":" + b.getId() + ",\"userId\":" + b.getId() + "}").andExpect(status().isOk());
        assertEquals(1, rows("ANNOUNCEMENT", p.getId()));
        assertEquals(a.getId(), jdbc.queryForObject("select member_id from meeting_attendance where meeting_id=?", Long.class, p.getId()));
        mvc.perform(get(path).with(as(b.getId())))
                .andExpect(jsonPath("$.data.myAttendance").value(nullValue()))
                .andExpect(jsonPath("$.data.completion").value("COMPLETION_PENDING"));

        attend(path, stranger, true).andExpect(status().isNotFound());
        attend(path, a, "{}").andExpect(status().isBadRequest());
        attend("/api/v1/meetings/987654321", a, true).andExpect(status().isNotFound());
        mvc.perform(post(path + "/attendance").contentType(MediaType.APPLICATION_JSON).content("{\"attended\":true}"))
                .andExpect(status().isUnauthorized());
        assertEquals(1, rows("ANNOUNCEMENT", p.getId()));

        // 확정 전(대기실 단계) 공고는 약속이 아니다
        var open = savePost(a, 1, Status.CLOSED, seoulNow().minusHours(2), seoulNow().minusHours(1));
        participations.save(new ParticipationEntity(open, b));
        attend("/api/v1/meetings/" + open.getId(), a, true).andExpect(status().isNotFound());
    }

    /** 기간: 약속 시각 전·취소된 약속·24시간 뒤는 409. 기간이 지나면 완료 안 됨으로 굳는다. */
    @Test
    void windowAndCancelledRules() throws Exception {
        var a = member("가람"); var b = member("나래");
        var future = confirmed(a, seoulNow().plusHours(2), b);
        attend("/api/v1/meetings/" + future.getId(), b, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("약속 시간이 되면 참석을 확인할 수 있어요."));
        mvc.perform(get("/api/v1/meetings/" + future.getId()).with(as(b.getId())))
                .andExpect(jsonPath("$.data.completion").value("UPCOMING"))
                .andExpect(jsonPath("$.data.canConfirmAttendance").value(false))
                .andExpect(jsonPath("$.data.participants[0].attended").value(nullValue()));

        var old = confirmed(a, seoulNow().minusHours(25), b);
        attend("/api/v1/meetings/" + old.getId(), a, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("참석 확인 기간(약속 뒤 24시간)이 지났어요."));
        mvc.perform(get("/api/v1/meetings/" + old.getId()).with(as(a.getId())))
                .andExpect(jsonPath("$.data.completion").value("NOT_COMPLETED"))
                .andExpect(jsonPath("$.data.canConfirmAttendance").value(false));

        // 기간 안에 두 명이 확인한 약속은 기간이 지나도 완료로 남는다
        var done = confirmed(a, seoulNow().minusHours(30), b);
        jdbc.update("insert into meeting_attendance(kind, meeting_id, member_id, attended, responded_at) values ('ANNOUNCEMENT', ?, ?, 1, ?), ('ANNOUNCEMENT', ?, ?, 1, ?)",
                done.getId(), a.getId(), seoulNow().minusHours(29), done.getId(), b.getId(), seoulNow().minusHours(29));
        mvc.perform(get("/api/v1/meetings/" + done.getId()).with(as(a.getId())))
                .andExpect(jsonPath("$.data.completion").value("COMPLETED"))
                .andExpect(jsonPath("$.data.canConfirmAttendance").value(false));

        var cancelled = confirmed(a, seoulNow().minusMinutes(5), b);
        jdbc.update("update confirmed_meeting set status='CANCELLED', cancel_reason='BY_MEMBER', cancelled_by=?, cancelled_at=? where post_id=?",
                a.getId(), seoulNow().minusHours(1), cancelled.getId());
        attend("/api/v1/meetings/" + cancelled.getId(), b, true).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("취소된 약속은 참석을 확인할 수 없어요."));
        mvc.perform(get("/api/v1/meetings/" + cancelled.getId()).with(as(b.getId())))
                .andExpect(jsonPath("$.data.completion").value("CANCELLED"))
                .andExpect(jsonPath("$.data.canConfirmAttendance").value(false));
        assertEquals(0, rows("ANNOUNCEMENT", cancelled.getId()));
    }

    /** 잘못 누른 것은 기간 안에서 스스로 고친다(이의 제기 대신 본인 정정). 바꾸면 완료 판정도 따라간다. */
    @Test
    void changingMyMindUpdatesCompletion() throws Exception {
        var a = member("가람"); var b = member("나래");
        var p = confirmed(a, seoulNow().minusMinutes(30), b);
        String path = "/api/v1/meetings/" + p.getId();
        attend(path, a, true).andExpect(status().isOk());
        attend(path, b, true).andExpect(jsonPath("$.data.completion").value("COMPLETED"));
        attend(path, b, false).andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("못 갔다고 남겼어요."))
                .andExpect(jsonPath("$.data.myAttendance").value("ABSENT"))
                .andExpect(jsonPath("$.data.completion").value("COMPLETION_PENDING"))
                .andExpect(jsonPath("$.data.attendedCount").value(1));
        assertEquals(2, rows("ANNOUNCEMENT", p.getId()));
        // 다른 사람에게 '못 갔어요'는 노쇼로 보이지 않는다(참석 표시만 없음)
        mvc.perform(get(path).with(as(a.getId())))
                .andExpect(jsonPath("$.data.participants[1].attended").value(false));
        mvc.perform(get(path).with(as(b.getId()))).andExpect(jsonPath("$.data.myAttendance").value("ABSENT"));
    }

    @Test
    void invitationMeetingNeedsBothPeople() throws Exception {
        var a = member("가람"); var b = member("나래"); var c = member("남");
        long inv = confirmedInvitation(a, b, seoulNow().minusHours(1));
        String path = "/api/v1/meetings/invitations/" + inv;
        attend(path, a, true).andExpect(jsonPath("$.data.completion").value("COMPLETION_PENDING"));
        attend(path, c, true).andExpect(status().isNotFound());
        attend(path, b, true).andExpect(jsonPath("$.data.completion").value("COMPLETED"));
        mvc.perform(get(path).with(as(b.getId())))
                .andExpect(jsonPath("$.data.completion").value("COMPLETED"))
                .andExpect(jsonPath("$.data.participants[0].attended").value(true));
        // 같은 번호의 공고 밥약 기록과 섞이지 않는다
        assertEquals(2, rows("INVITATION", inv));
        assertEquals(0, jdbc.queryForObject("select count(*) from meeting_attendance where kind='ANNOUNCEMENT' and meeting_id=? and member_id in (?, ?)",
                Integer.class, inv, a.getId(), b.getId()));

        long future = confirmedInvitation(a, b, seoulNow().plusDays(1));
        attend("/api/v1/meetings/invitations/" + future, a, true).andExpect(status().isConflict());
    }

    /** 같은 사람이 여러 번 동시에 눌러도 한 줄, 여러 사람이 동시에 눌러도 각자 한 줄. */
    @Test
    void concurrentConfirmationsKeepOneRowPerPerson() throws Exception {
        var a = member("가람"); var b = member("나래"); var c = member("다온");
        var p = confirmed(a, seoulNow().minusMinutes(20), b, c);
        String path = "/api/v1/meetings/" + p.getId();
        var pool = Executors.newFixedThreadPool(9);
        var start = new CountDownLatch(1);
        var results = new ArrayList<Future<Integer>>();
        for (int i = 0; i < 9; i++) {
            var who = List.of(a, b, c).get(i % 3);
            results.add(pool.submit(() -> {
                start.await();
                return attend(path, who, true).andReturn().getResponse().getStatus();
            }));
        }
        start.countDown();
        for (var r : results) assertEquals(200, r.get(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertEquals(3, rows("ANNOUNCEMENT", p.getId()));
        mvc.perform(get(path).with(as(c.getId())))
                .andExpect(jsonPath("$.data.attendedCount").value(3))
                .andExpect(jsonPath("$.data.completion").value("COMPLETED"));
    }

    /** 운영(ddl-auto=validate)용 db/meeting_attendance.sql 이 Hibernate가 만드는 표와 같은 모양이고 다시 실행해도 된다. */
    @Test
    void migrationMatchesTheEntityTable() throws Exception {
        String sql = Files.readString(Path.of("db/meeting_attendance.sql")).replaceAll("(?m)--.*$", "");
        jdbc.execute("drop table if exists meeting_attendance_mig");
        for (String stmt : sql.replace("EXISTS meeting_attendance (", "EXISTS meeting_attendance_mig (").split(";"))
            if (!stmt.isBlank()) jdbc.execute(stmt.trim());
        for (String stmt : sql.split(";")) // 원래 표에 다시 실행해도 된다(IF NOT EXISTS)
            if (!stmt.isBlank()) jdbc.execute(stmt.trim());
        String cols = "select column_name, data_type, character_maximum_length, is_nullable, column_key from information_schema.columns"
                + " where table_schema = database() and table_name = ? order by column_name";
        assertEquals(jdbc.queryForList(cols, "meeting_attendance"), jdbc.queryForList(cols, "meeting_attendance_mig"));
        String uniq = "select index_name, column_name, seq_in_index, non_unique from information_schema.statistics"
                + " where table_schema = database() and table_name = ? and index_name <> 'PRIMARY' order by index_name, seq_in_index";
        assertEquals(jdbc.queryForList(uniq, "meeting_attendance"), jdbc.queryForList(uniq, "meeting_attendance_mig"));
        jdbc.execute("drop table meeting_attendance_mig");
    }
}
