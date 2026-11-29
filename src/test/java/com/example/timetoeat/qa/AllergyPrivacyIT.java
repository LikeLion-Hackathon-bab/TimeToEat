package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.referral.entity.ReferralCode;
import com.example.timetoeat.domain.referral.repository.ReferralCodeRepository;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 다른 회원 프로필 상세의 알레르기(건강 정보)는 본인·친구·같은 초대(대기·수락)·같은 공고 상대에게만 보인다.
 * 그 밖의 회원에게는 빈 목록과 allergiesHidden=true. 좋아요·싫어요(직접 입력 포함)는 그대로.
 */
@AutoConfigureMockMvc
class AllergyPrivacyIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ReferralCodeRepository referrals;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private MemberEntity withAllergy(String name) throws Exception {
        var m = member(name);
        mvc.perform(post("/api/v1/onboarding").with(as(m.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userName\":\"" + name + "\",\"likedCodes\":[\"90010001\"],"
                                + "\"allergyCodes\":[\"90020005\"],\"customAllergyLabels\":[\"땅콩\"],"
                                + "\"customLikedLabels\":[\"마라탕\"],\"customDislikedLabels\":[\"고수\"]}"))
                .andExpect(status().isNoContent());
        return m;
    }

    private ResultActions detail(long viewer, long target) throws Exception {
        return mvc.perform(get("/api/v1/members/" + target + "/profile/detail").with(as(viewer))).andExpect(status().isOk());
    }

    private void expectVisible(long viewer, long target) throws Exception {
        detail(viewer, target)
                .andExpect(jsonPath("$.data.allergiesHidden").value(false))
                .andExpect(jsonPath("$.data.allergies[0].code").value("90020005"))
                .andExpect(jsonPath("$.data.customAllergyLabels", contains("땅콩")))
                .andExpect(jsonPath("$.data.customLikedLabels", contains("마라탕")))
                .andExpect(jsonPath("$.data.customDislikedLabels", contains("고수")));
    }

    private void expectHidden(long viewer, long target) throws Exception {
        detail(viewer, target)
                .andExpect(jsonPath("$.data.allergiesHidden").value(true))
                .andExpect(jsonPath("$.data.allergies", empty()))
                .andExpect(jsonPath("$.data.customAllergyLabels", empty()))
                .andExpect(jsonPath("$.data.likes[0].code").value("90010001"))
                .andExpect(jsonPath("$.data.customLikedLabels", contains("마라탕")))
                .andExpect(jsonPath("$.data.customDislikedLabels", contains("고수")));
    }

    private void invitation(MemberEntity from, MemberEntity to, String status) {
        jdbc.update("insert into invitation (inviter_id, invitee_id, message, status, created_at) values (?, ?, '밥', ?, ?)",
                from.getId(), to.getId(), status, LocalDateTime.now());
    }

    @Test
    void strangerSeesNoAllergiesButOwnerSeesThem() throws Exception {
        var target = withAllergy("대상");
        var stranger = member("모르는사람");
        expectHidden(stranger.getId(), target.getId());
        expectVisible(target.getId(), target.getId());
        mvc.perform(get("/api/v1/members/me/profile/detail").with(as(target.getId())))
                .andExpect(jsonPath("$.data.customAllergyLabels", contains("땅콩")));
    }

    @Test
    void referralFriendSeesAllergies() throws Exception {
        var target = withAllergy("대상");
        var friend = member("친구");
        var code = ReferralCode.builder().inviter(target)
                .code(UUID.randomUUID().toString().replace("-", "").substring(0, 10))
                .expiresAt(LocalDateTime.now().plusDays(1)).build();
        code.markUsed(friend, LocalDateTime.now());
        referrals.save(code);
        expectVisible(friend.getId(), target.getId());
    }

    @Test
    void pendingOrApprovedInvitationEitherDirectionSeesAllergies() throws Exception {
        var target = withAllergy("대상");
        var invitee = member("초대받음");
        var inviter = member("초대함");
        var rejected = member("거절됨");
        invitation(target, invitee, "PENDING");
        invitation(inviter, target, "APPROVED");
        invitation(rejected, target, "REJECTED");
        expectVisible(invitee.getId(), target.getId());
        expectVisible(inviter.getId(), target.getId());
        expectHidden(rejected.getId(), target.getId());
    }

    @Test
    void samePostOwnerOrParticipantsSeeAllergies() throws Exception {
        var target = withAllergy("대상");
        var owner = member("공고주인");
        var other = member("같이참여");
        var outsider = member("다른공고");
        var post = savePost(owner, 3, Status.CLOSED, LocalDateTime.now().plusHours(1), LocalDateTime.now().plusDays(1));
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", post.getId(), target.getId());
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", post.getId(), other.getId());
        openPost(outsider, 3);
        expectVisible(owner.getId(), target.getId());
        expectVisible(other.getId(), target.getId());
        expectHidden(outsider.getId(), target.getId());

        // 대상이 공고 주인이고 보는 사람이 참여자인 방향
        var target2 = withAllergy("주인대상");
        var p2 = openPost(target2, 3);
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", p2.getId(), outsider.getId());
        expectVisible(outsider.getId(), target2.getId());
        expectHidden(other.getId(), target2.getId());
    }
}
