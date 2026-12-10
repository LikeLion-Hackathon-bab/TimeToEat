package com.example.timetoeat.qa;

import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.coupon.service.CouponRedemptionService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** SA-5: 예전 본인 사용 API 는 기본 설정에서 410 이고 쿠폰은 미사용으로 남는다. 사용 코드 받기는 그대로 된다. */
class LegacyCouponUseClosedIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired CouponCommandService coupons;
    @Autowired CouponRedemptionService redemption;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), null, Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    @Test
    void legacyUseIsGoneAndCouponStaysUnused() throws Exception {
        MemberEntity me = member("옛쿠폰");
        long id = coupons.issueRewardCoupon(me.getId(), "WEEK").getCouponId();

        mvc.perform(post("/api/v1/coupons/" + id + "/use").with(as(me)))
                .andExpect(status().isGone())
                .andExpect(jsonPath("$.code").value("COUPON_LEGACY_USE_CLOSED"));
        assertFalse(jdbc.queryForObject("select used_at is not null from member_coupon where id=?", Boolean.class, id));

        mvc.perform(post("/api/v1/coupons/" + id + "/redemptions").with(as(me)))
                .andExpect(status().isCreated());
        assertEquals(1, jdbc.queryForObject("select count(*) from coupon_redemption where coupon_id=?", Integer.class, id));
    }
}
