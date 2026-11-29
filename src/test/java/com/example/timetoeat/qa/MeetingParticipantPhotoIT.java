package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationEntity;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.hibernate.resource.jdbc.spi.StatementInspector;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** #262: 내 밥약 목록·상세의 participants 에 profileImageUrl 이 붙고, 밥약 수가 늘어도 쿼리 수는 그대로다. */
@AutoConfigureMockMvc
// 확정 알림은 다른 스레드(noti-*)에서 쿼리를 날린다. 요청 스레드의 쿼리만 세려고 검사기를 붙인다.
@org.springframework.test.context.TestPropertySource(properties =
        "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.example.timetoeat.qa.MeetingParticipantPhotoIT$ThreadQueryCounter")
class MeetingParticipantPhotoIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired InvitationRepository invitations;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private MemberEntity withPhoto(String name, String url) {
        var m = member(name);
        m.updateProfile(null, url, null);
        return members.save(m);
    }

    /** owner 가 모집하고 friend 가 참여한 확정 공고 밥약. */
    private long confirmedMeal(MemberEntity owner, MemberEntity friend) throws Exception {
        var p = savePost(owner, 1, Status.CLOSED, LocalDateTime.now(), LocalDateTime.now().plusDays(1));
        participations.save(new ParticipationEntity(p, friend));
        mvc.perform(post("/api/v1/meetings/" + p.getId() + "/result").header("X-Room-Key", ROOM_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"초밥집\"}"))
                .andExpect(status().isNoContent());
        return p.getId();
    }

    @Test
    void announcementParticipantsCarryProfileImageUrl() throws Exception {
        var owner = withPhoto("모집자", "https://cdn.example.invalid/owner.png");
        var friend = member("사진없는친구");
        long id = confirmedMeal(owner, friend);

        mvc.perform(get("/api/v1/meetings/" + id).with(as(friend.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.participants[0].userId").value(owner.getId()))
                .andExpect(jsonPath("$.data.participants[0].profileImageUrl").value("https://cdn.example.invalid/owner.png"))
                .andExpect(jsonPath("$.data.participants[1].userId").value(friend.getId()))
                // 사진이 없으면 키는 있고 값이 null
                .andExpect(jsonPath("$.data.participants[1].profileImageUrl").exists())
                .andExpect(jsonPath("$.data.participants[1].profileImageUrl").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(get("/api/v1/meetings").with(as(owner.getId())))
                .andExpect(jsonPath("$.data[0].participants[0].profileImageUrl").value("https://cdn.example.invalid/owner.png"));
    }

    @Test
    void invitationParticipantsCarryProfileImageUrl() throws Exception {
        var inviter = withPhoto("보낸사람", "https://cdn.example.invalid/inviter.png");
        var invitee = withPhoto("받은사람", "https://cdn.example.invalid/invitee.png");
        long id = invitations.save(new InvitationEntity(null, inviter, invitee, "밥", InvitationStatus.APPROVED, LocalDateTime.now())).getId();
        mvc.perform(post("/api/v1/meetings/invitations/" + id + "/result").header("X-Room-Key", ROOM_KEY)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"meetingAt\":\"2030-01-02T12:00:00+09:00\",\"location\":\"강남역\",\"restaurant\":\"국밥집\"}"))
                .andExpect(status().isNoContent());

        mvc.perform(get("/api/v1/meetings/invitations/" + id).with(as(invitee.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.participants[0].profileImageUrl").value("https://cdn.example.invalid/inviter.png"))
                .andExpect(jsonPath("$.data.participants[1].profileImageUrl").value("https://cdn.example.invalid/invitee.png"));
    }

    @Test
    void listQueryCountDoesNotGrowWithMeetings() throws Exception {
        var me = withPhoto("나", "https://cdn.example.invalid/me.png");
        confirmedMeal(me, withPhoto("친구1", "https://cdn.example.invalid/1.png"));
        long one = countListQueries(me);

        for (int i = 2; i <= 4; i++) confirmedMeal(me, withPhoto("친구" + i, "https://cdn.example.invalid/" + i + ".png"));
        long four = countListQueries(me);

        assertTrue(one > 0, "검사기가 쿼리를 세고 있어야 한다");
        assertEquals(one, four, "밥약 1개와 4개의 목록 조회 쿼리 수가 같아야 한다(N+1 없음)");
    }

    private long countListQueries(MemberEntity me) throws Exception {
        ThreadQueryCounter.start();
        try {
            mvc.perform(get("/api/v1/meetings").with(as(me.getId()))).andExpect(status().isOk());
            return ThreadQueryCounter.count();
        } finally {
            ThreadQueryCounter.stop();
        }
    }

    /** 세기 시작한 스레드(MockMvc 요청은 시험 스레드에서 돈다)의 SQL만 센다. */
    public static class ThreadQueryCounter implements StatementInspector {
        private static final ThreadLocal<long[]> COUNT = new ThreadLocal<>();
        static void start() { COUNT.set(new long[1]); }
        static long count() { return COUNT.get()[0]; }
        static void stop() { COUNT.remove(); }
        @Override public String inspect(String sql) {
            var c = COUNT.get();
            if (c != null) c[0]++;
            return sql;
        }
    }
}
