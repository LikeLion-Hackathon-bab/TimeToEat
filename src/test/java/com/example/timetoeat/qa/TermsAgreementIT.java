package com.example.timetoeat.qa;

import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import static org.hamcrest.Matchers.empty;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** E2E-01 · TC-D008: 필수 약관 동의와 기록, 알레르기 별도 동의(#326). */
@AutoConfigureMockMvc
class TermsAgreementIT extends QaIntegrationSupport {
    private static final String V = TermsType.SERVICE.getVersion();
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private ResultActions agree(long me, String items) throws Exception {
        return mvc.perform(post("/api/v1/members/me/agreements").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"agreements\":[" + items + "]}"));
    }

    private static String it(String type, boolean agreed) {
        return "{\"type\":\"" + type + "\",\"version\":\"" + V + "\",\"agreed\":" + agreed + "}";
    }

    private static final String REQUIRED = it("AGE_14", true) + "," + it("SERVICE", true) + "," + it("PRIVACY", true);

    private ResultActions onboard(long me, boolean withAllergy) throws Exception {
        return mvc.perform(post("/api/v1/onboarding").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"userName\":\"약관\",\"likedCodes\":[\"90010001\"]"
                        + (withAllergy ? ",\"allergyCodes\":[\"90020005\"],\"customAllergyLabels\":[\"땅콩\"]" : "") + "}"));
    }

    private int rows(long me) {
        return jdbc.queryForObject("select count(*) from member_agreement where member_id=?", Integer.class, me);
    }

    private int prefRows(long me) {
        return jdbc.queryForObject("select count(*) from member_food_preference where member_id=?", Integer.class, me);
    }

    @Test
    void termsArePublic() throws Exception {
        mvc.perform(get("/api/v1/terms"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(TermsType.values().length))
                .andExpect(jsonPath("$.data[?(@.type=='SERVICE')].required").value(true))
                .andExpect(jsonPath("$.data[?(@.type=='PRIVACY_POLICY')].consent").value(false));
    }

    @Test
    void onboardingWithoutRequiredTermsIsRejectedAndSavesNothing() throws Exception {
        long me = memberWithoutAgreements("미동의").getId();
        mvc.perform(get("/api/v1/members/me/agreements").with(as(me)))
                .andExpect(jsonPath("$.data.allRequiredAgreed").value(false));
        onboard(me, false).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUIRED_TERMS_NOT_AGREED"));
        assertEquals(0, prefRows(me));
        assertEquals("미동의", members.findById(me).orElseThrow().getUsername());

        // 필수 일부만 → 400, 기록 0줄
        agree(me, it("SERVICE", true)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUIRED_TERMS_NOT_AGREED"));
        assertEquals(0, rows(me));
    }

    @Test
    void requiredOnlyThenOnboardingWorksAndOptionalRefusalIsAllowed() throws Exception {
        long me = memberWithoutAgreements("필수만").getId();
        agree(me, REQUIRED + "," + it("MARKETING", false) + "," + it("ALLERGY", false))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.allRequiredAgreed").value(true))
                .andExpect(jsonPath("$.data.items[?(@.type=='MARKETING')].agreed").value(false));
        // 알레르기는 별도 동의 없이 저장할 수 없다(가입 저장·프로필 수정 모두). 가입 저장은 한 번만 되므로 먼저 본다(#499).
        onboard(me, true).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ALLERGY_CONSENT_REQUIRED"));
        assertEquals(0, prefRows(me));
        onboard(me, false).andExpect(status().isNoContent());
        assertEquals(1, prefRows(me));
        mvc.perform(post("/api/v1/preferences/onboarding").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customAllergyLabels\":[\"게\"]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ALLERGY_CONSENT_REQUIRED"));
        assertEquals(1, prefRows(me));
    }

    @Test
    void withdrawingAllergyConsentDeletesAllergies() throws Exception {
        long me = memberWithoutAgreements("철회").getId();
        agree(me, REQUIRED + "," + it("ALLERGY", true)).andExpect(status().isOk());
        onboard(me, true).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/members/me/profile/detail").with(as(me)))
                .andExpect(jsonPath("$.data.allergies[0].code").value("90020005"));

        agree(me, it("ALLERGY", false)).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[?(@.type=='ALLERGY')].agreed").value(false));
        mvc.perform(get("/api/v1/members/me/profile/detail").with(as(me)))
                .andExpect(jsonPath("$.data.allergies", empty()))
                .andExpect(jsonPath("$.data.customAllergyLabels", empty()))
                .andExpect(jsonPath("$.data.likes[0]").exists());
    }

    @Test
    void requiredCannotBeWithdrawnAndStaleVersionIsConflict() throws Exception {
        long me = memberWithoutAgreements("버전").getId();
        agree(me, REQUIRED).andExpect(status().isOk());
        agree(me, it("PRIVACY", false)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("REQUIRED_TERMS_CANNOT_WITHDRAW"));
        agree(me, "{\"type\":\"MARKETING\",\"version\":\"2000-01-01\",\"agreed\":true}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("TERMS_VERSION_MISMATCH"));
        agree(me, "{\"type\":\"NOPE\",\"version\":\"" + V + "\",\"agreed\":true}").andExpect(status().isBadRequest());
        assertEquals(3, rows(me));
    }

    @Test
    void doubleSubmitAtSameMomentWritesOneSetOfRows() throws Exception {
        long me = memberWithoutAgreements("두번").getId();
        Callable<Integer> call = () -> agree(me, REQUIRED + "," + it("MARKETING", true))
                .andReturn().getResponse().getStatus();
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(call);
            var b = pool.submit(call);
            assertEquals(200, a.get());
            assertEquals(200, b.get());
        } finally {
            pool.shutdown();
        }
        assertEquals(4, rows(me));
    }

    @Test
    void allergiesOfMemberWithoutConsentAreHiddenFromOthers() throws Exception {
        // 약관 기능 전에 알레르기를 저장한 회원(동의 기록 없음)
        var old = memberWithoutAgreements("기존");
        jdbc.update("insert into member_food_preference (member_id, food_code, type) values (?, '90020005', 'ALLERGY')",
                old.getId());
        var friend = member("친구");
        befriend(old, friend);
        mvc.perform(get("/api/v1/members/" + old.getId() + "/profile/detail").with(as(friend.getId())))
                .andExpect(jsonPath("$.data.allergiesHidden").value(true))
                .andExpect(jsonPath("$.data.allergies", empty()));
        // 본인은 보고 지울 수 있다
        mvc.perform(get("/api/v1/members/me/profile/detail").with(as(old.getId())))
                .andExpect(jsonPath("$.data.allergies[0].code").value("90020005"));
        agree(old.getId(), it("ALLERGY", false)).andExpect(status().isOk());
        assertEquals(0, prefRows(old.getId()));
    }

    @Test
    void staleBearerDoesNotBlockPublicTerms() throws Exception {
        mvc.perform(get("/api/v1/terms").header("Authorization", "Bearer expired.or.broken"))
                .andExpect(status().isOk());
    }

    @Test
    void needsLogin() throws Exception {
        mvc.perform(get("/api/v1/members/me/agreements")).andExpect(status().isUnauthorized());
    }
}
