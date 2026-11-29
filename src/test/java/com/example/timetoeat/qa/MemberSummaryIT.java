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

    private void meal(com.example.timetoeat.domain.member.entity.MemberEntity owner,
                      com.example.timetoeat.domain.member.entity.MemberEntity friend, LocalDateTime meetingAt) throws Exception {
        var p = savePost(owner, 1, Status.CLOSED, LocalDateTime.now(), meetingAt);
        participations.save(new ParticipationEntity(p, friend));
        mvc.perform(post("/api/v1/meetings/" + p.getId() + "/result").header("X-Room-Key", ROOM_KEY)
                .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"국밥집\"}")).andExpect(status().isNoContent());
    }

    @Test
    void summaryMatchesFriendAndMeetingLists() throws Exception {
        var me = member("윤하율"); var a = member("서도윤"); var b = member("장시우"); var stranger = member("권예린");
        befriend(me, a);
        befriend(b, me);
        LocalDateTime now = LocalDateTime.now(ZoneId.of("Asia/Seoul"));
        meal(me, a, now.minusDays(2));
        meal(b, me, now.plusDays(1));
        meal(stranger, a, now.plusDays(2)); // 내 밥약 아님

        mvc.perform(get("/api/v1/members/me/summary").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.friends").value(2))
                .andExpect(jsonPath("$.data.meetingsDone").value(1))
                .andExpect(jsonPath("$.data.meetingsPlanned").value(1));

        mvc.perform(get("/api/v1/members/me/summary").with(as(stranger.getId())))
                .andExpect(jsonPath("$.data.friends").value(0))
                .andExpect(jsonPath("$.data.meetingsDone").value(0))
                .andExpect(jsonPath("$.data.meetingsPlanned").value(1));
    }
}
