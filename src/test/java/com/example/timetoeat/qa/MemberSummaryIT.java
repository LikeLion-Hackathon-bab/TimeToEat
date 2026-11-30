package com.example.timetoeat.qa;

import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 내 요약(친구 수·완료 밥약·예정 밥약)은 친구 목록·밥약 목록과 같은 값이어야 한다(예전에는 임의 숫자). */
@AutoConfigureMockMvc
class MemberSummaryIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long meal(com.example.timetoeat.domain.member.entity.MemberEntity owner,
                      com.example.timetoeat.domain.member.entity.MemberEntity friend, LocalDateTime meetingAt) throws Exception {
        var p = savePost(owner, 1, Status.CLOSED, LocalDateTime.now(), meetingAt);
        participations.save(new ParticipationEntity(p, friend));
        mvc.perform(post("/api/v1/meetings/" + p.getId() + "/result").header("X-Room-Key", ROOM_KEY)
                .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"국밥집\"}")).andExpect(status().isNoContent());
        return p.getId();
    }

    private void attended(long postId, com.example.timetoeat.domain.member.entity.MemberEntity who, boolean value) {
        jdbc.update("insert into meeting_attendance (kind, meeting_id, member_id, attended, responded_at) values ('ANNOUNCEMENT', ?, ?, ?, now())",
                postId, who.getId(), value);
    }

    @Test
    void summaryMatchesFriendAndMeetingLists() throws Exception {
        var me = member("윤하율"); var a = member("서도윤"); var b = member("장시우"); var stranger = member("권예린");
        befriend(me, a);
        befriend(b, me);
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        long together = meal(me, a, now.minusDays(2)); // 둘 다 참석 확인 → 함께 먹은 밥약
        attended(together, me, true); attended(together, a, true);
        long iMissed = meal(me, b, now.minusHours(3)); // 완료됐지만 나는 못 갔다고 남김 → 세지 않음
        participations.save(new ParticipationEntity(posts.findById(iMissed).orElseThrow(), a));
        attended(iMissed, a, true); attended(iMissed, b, true); attended(iMissed, me, false);
        meal(me, a, now.minusDays(3)); // 아무도 확인 안 해 완료 안 됨 → 세지 않음
        long cancelled = meal(me, a, now.minusDays(4)); // 취소된 약속 → 세지 않음
        jdbc.update("update confirmed_meeting set status='CANCELLED' where post_id=?", cancelled);
        meal(b, me, now.plusDays(1));
        meal(stranger, a, now.plusDays(2)); // 내 밥약 아님

        mvc.perform(get("/api/v1/members/me/summary").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.friends").value(2))
                .andExpect(jsonPath("$.data.meetingsDone").value(1)) // 참석 확인으로 완료된 1건만
                .andExpect(jsonPath("$.data.meetingsPlanned").value(1));

        mvc.perform(get("/api/v1/members/me/summary").with(as(stranger.getId())))
                .andExpect(jsonPath("$.data.friends").value(0))
                .andExpect(jsonPath("$.data.meetingsDone").value(0))
                .andExpect(jsonPath("$.data.meetingsPlanned").value(1));
    }
}
