package com.example.timetoeat.qa;

import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.service.MarketingConsentLookup;
import com.example.timetoeat.domain.notification.service.NotificationCommandService;
import com.example.timetoeat.domain.terms.entity.TermsType;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.infra.push.PushSender;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 알림 설정 저장·조회, 본인 설정만, 입력 검사, 끈 묶음은 푸시 0건·알림함 1건. */
@AutoConfigureMockMvc
class NotificationSettingIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired NotificationCommandService notifications;
    @Autowired MarketingConsentLookup marketingConsent;
    @MockitoBean PushSender push;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private org.springframework.test.web.servlet.ResultActions patchSettings(long memberId, String json) throws Exception {
        return mvc.perform(patch("/api/v1/notifications/settings").with(as(memberId))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void defaultsThenPartialUpdateIsKeptPerMember() throws Exception {
        long me = member("설정").getId();
        long other = member("남").getId();

        mvc.perform(get("/api/v1/notifications/settings").with(as(me))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pushEnabled").value(true))
                .andExpect(jsonPath("$.data.activity").value(true))
                .andExpect(jsonPath("$.data.quietEnabled").value(false))
                .andExpect(jsonPath("$.data.quietStart").value("22:00"))
                .andExpect(jsonPath("$.data.quietEnd").value("08:00"));
        assertEquals(0, jdbc.queryForObject("select count(*) from notification_setting where member_id=?", Integer.class, me),
                "조회만으로 행을 만들지 않는다");

        patchSettings(me, "{\"activity\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activity").value(false))
                .andExpect(jsonPath("$.data.meal").value(true));
        patchSettings(me, "{\"quietEnabled\":true,\"quietStart\":\"23:30\",\"quietEnd\":\"07:00\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.activity").value(false))
                .andExpect(jsonPath("$.data.quietStart").value("23:30"));

        mvc.perform(get("/api/v1/notifications/settings").with(as(me)))
                .andExpect(jsonPath("$.data.activity").value(false))
                .andExpect(jsonPath("$.data.quietEnabled").value(true))
                .andExpect(jsonPath("$.data.quietEnd").value("07:00"));
        mvc.perform(get("/api/v1/notifications/settings").with(as(other)))
                .andExpect(jsonPath("$.data.activity").value(true))
                .andExpect(jsonPath("$.data.quietEnabled").value(false));
        assertEquals(1, jdbc.queryForObject("select count(*) from notification_setting", Integer.class)
                - jdbc.queryForObject("select count(*) from notification_setting where member_id<>?", Integer.class, me));
    }

    @Test
    void badInputIsRejectedAndNothingChanges() throws Exception {
        long me = member("잘못").getId();
        patchSettings(me, "{\"quietStart\":\"25:00\"}").andExpect(status().isBadRequest());
        patchSettings(me, "{\"quietStart\":\"9:00\"}").andExpect(status().isBadRequest());
        patchSettings(me, "{\"quietStart\":\"08:00\",\"quietEnd\":\"08:00\"}").andExpect(status().isBadRequest());
        assertEquals(0, jdbc.queryForObject("select count(*) from notification_setting where member_id=?", Integer.class, me));
        mvc.perform(get("/api/v1/notifications/settings")).andExpect(status().isUnauthorized());
        mvc.perform(patch("/api/v1/notifications/settings").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void turnedOffGroupSkipsPushButKeepsTheInboxItem() throws Exception {
        long me = member("끔").getId();
        patchSettings(me, "{\"activity\":false}").andExpect(status().isOk());
        String likedKey = "POST_LIKED:qa-setting-" + me;
        notifications.notify(me, NotificationType.POST_LIKED, "좋아요", "본문", "/post/1", likedKey);
        assertEquals(1, jdbc.queryForObject("select count(*) from notification where dedup_key=?", Integer.class, likedKey));
        verify(push, never()).send(eq(me), any());

        notifications.notify(me, NotificationType.INVITATION_SENT, "초대", "본문", "/read-invitation/1", "INVITATION_SENT:qa-setting-" + me);
        verify(push, times(1)).send(eq(me), any());

        patchSettings(me, "{\"pushEnabled\":false}").andExpect(status().isOk());
        notifications.notify(me, NotificationType.MEETING_CONFIRMED, "확정", "본문", "/meeting", "MEETING_CONFIRMED:qa-setting-" + me);
        verify(push, times(1)).send(eq(me), any());
        assertEquals(3, jdbc.queryForObject("select count(*) from notification where receiver_id=?", Integer.class, me));
    }

    @Test
    void twoDevicesCannotMakeStartEqualEnd() throws Exception {
        long me = member("두기기").getId();
        patchSettings(me, "{\"quietEnabled\":true}").andExpect(status().isOk()); // 22:00~08:00
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        var ready = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.Callable<Integer> a = () -> { ready.await();
            return patchSettings(me, "{\"quietStart\":\"09:00\"}").andReturn().getResponse().getStatus(); };
        java.util.concurrent.Callable<Integer> b = () -> { ready.await();
            return patchSettings(me, "{\"quietEnd\":\"09:00\"}").andReturn().getResponse().getStatus(); };
        var fa = pool.submit(a); var fb = pool.submit(b);
        ready.countDown();
        int sa = fa.get(), sb = fb.get();
        pool.shutdown();
        assertEquals(1, (sa == 200 ? 1 : 0) + (sb == 200 ? 1 : 0), "하나만 저장되고 다른 하나는 400: " + sa + "," + sb);
        var row = jdbc.queryForMap("select quiet_start, quiet_end from notification_setting where member_id=?", me);
        assertNotEquals(row.get("quiet_start").toString(), row.get("quiet_end").toString());
    }

    @Test
    void adsAreNotPushedWithoutConsent() {
        long me = memberWithoutAgreements("광고").getId();
        notifications.notify(me, NotificationType.DISCOUNT_NEWS, "할인", "본문", "/noti", "DISCOUNT_NEWS:qa-setting-" + me);
        verify(push, never()).send(eq(me), any());
    }

    /** 광고 동의는 약관 동의 기록(MARKETING)의 마지막 줄을 따른다. 지난 버전 동의는 동의로 보지 않는다. */
    @Test
    void marketingConsentFollowsTheLatestAgreementRow() {
        long me = memberWithoutAgreements("광고동의").getId();
        assertFalse(marketingConsent.agreed(me));

        String sql = "insert into member_agreement(member_id, terms_type, terms_version, agreed, created_at) values (?,?,?,?,now())";
        jdbc.update(sql, me, "MARKETING", "2000-01-01", true);
        assertFalse(marketingConsent.agreed(me), "지난 버전 동의");

        jdbc.update(sql, me, "MARKETING", TermsType.MARKETING.getVersion(), true);
        assertTrue(marketingConsent.agreed(me));

        jdbc.update(sql, me, "MARKETING", TermsType.MARKETING.getVersion(), false);
        assertFalse(marketingConsent.agreed(me), "철회");
    }
}
