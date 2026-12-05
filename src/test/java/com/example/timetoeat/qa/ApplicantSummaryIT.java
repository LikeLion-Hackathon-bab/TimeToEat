package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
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

/** N-B7: 승인제 신청 목록에 소개·지난 밥약 수·친구 여부를 함께 준다. */
@AutoConfigureMockMvc
class ApplicantSummaryIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** host 가 올리고 who 가 참여해 이미 만난 확정 밥약 하나. */
    private void pastMeal(MemberEntity host, MemberEntity who, boolean cancelled) {
        var past = LocalDateTime.now(ZoneId.of("Asia/Seoul")).minusDays(2);
        var p = savePost(host, 1, Status.COMPLETED, past.minusHours(1), past);
        participations.save(new ParticipationEntity(p, who));
        jdbc.update("insert into confirmed_meeting(post_id, restaurant, status) values (?, '국밥집', ?)", p.getId(),
                cancelled ? "CANCELLED" : "CONFIRMED");
    }

    @Test
    void pendingListShowsBioMealCountAndFriend() throws Exception {
        var host = member("한지우"); var seojun = member("윤서준"); var yerin = member("강예린");
        jdbc.update("update member set bio = ? where id = ?", "학식 좋아해요", seojun.getId());
        befriend(host, seojun);
        pastMeal(member("최수아"), seojun, false);
        pastMeal(seojun, member("박하린"), false); // 내가 올린 밥약도 센다
        pastMeal(member("김도현"), seojun, true);  // 취소된 밥약은 뺀다
        var p = openPost(host, 3);
        jdbc.update("update post set approval_required = true where id=?", p.getId());
        for (var who : new MemberEntity[]{seojun, yerin})
            mvc.perform(post("/api/v1/participate/{id}", p.getId()).with(as(who))).andExpect(status().isOk());

        mvc.perform(get("/api/v1/posts/{id}/requests", p.getId()).with(as(host)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[0].name").value("윤서준"))
                .andExpect(jsonPath("$.data[0].bio").value("학식 좋아해요"))
                .andExpect(jsonPath("$.data[0].meetingCount").value(2))
                .andExpect(jsonPath("$.data[0].friend").value(true))
                .andExpect(jsonPath("$.data[1].name").value("강예린"))
                .andExpect(jsonPath("$.data[1].meetingCount").value(0))
                .andExpect(jsonPath("$.data[1].friend").value(false));
    }
}
