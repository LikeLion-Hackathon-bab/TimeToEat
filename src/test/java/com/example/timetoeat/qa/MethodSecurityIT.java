package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.moderation.controller.AdminModerationController;
import com.example.timetoeat.domain.referral.controller.ReferralQueryController;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * SA-3: @PreAuthorize 가 URL 규칙과 따로 실제로 검사된다. 컨트롤러 빈을 URL 규칙을 거치지 않고 직접 불러 확인한다.
 * 허용 경로(약관 본문·초대 미리보기)는 그대로 로그인 없이 열린다.
 */
class MethodSecurityIT extends QaIntegrationSupport {
    @Autowired AdminModerationController adminController;
    @Autowired ReferralQueryController referralController;
    @Autowired MockMvc mvc;

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private void loginAs(MemberEntity m, Role role) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), null, role));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    @Test
    void adminAnnotationRejectsMemberEvenWithoutUrlRule() {
        MemberEntity m = member("메서드회원");
        loginAs(m, Role.ROLE_MEMBER);
        assertThatThrownBy(() -> adminController.me(m.getId())).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void adminAnnotationLetsAdminThrough() {
        MemberEntity m = member("메서드관리자");
        jdbc.update("update member set role='ROLE_ADMIN' where id=?", m.getId());
        loginAs(m, Role.ROLE_ADMIN);
        assertThat(adminController.me(m.getId()).getData()).isEqualTo(m.getId());
    }

    @Test
    void isAuthenticatedAnnotationRejectsNoLogin() {
        MemberEntity m = member("메서드비로그인");
        assertThatThrownBy(() -> referralController.myReferrals(m.getId()))
                .isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        loginAs(m, Role.ROLE_MEMBER);
        assertThat(referralController.myReferrals(m.getId()).getCode()).isEqualTo("OK");
    }

    @Test
    void publicEndpointsStayOpen() throws Exception {
        mvc.perform(get("/api/v1/terms")).andExpect(status().isOk());
        // 없는 코드라 404 지만 로그인 요구(401·403)는 아니다
        mvc.perform(get("/api/v1/referrals/preview").param("code", "NOPE000000")).andExpect(status().isNotFound());
    }
}
