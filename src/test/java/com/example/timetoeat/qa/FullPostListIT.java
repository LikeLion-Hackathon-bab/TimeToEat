package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** #404 꽉 찬 공고도 목록에 보여 빈자리 알림을 켤 수 있게. */
@AutoConfigureMockMvc
class FullPostListIT extends QaIntegrationSupport {

    @Autowired MockMvc mvc;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static LocalDateTime seoulNow() { return LocalDateTime.now(ZoneId.of("Asia/Seoul")).withSecond(0).withNano(0); }

    private PostEntity recruit(MemberEntity owner, int target) {
        var now = seoulNow();
        return savePost(owner, target, Status.OPEN, now.plusHours(2), now.plusDays(1));
    }

    private List<Integer> listIds(MemberEntity who, String query) throws Exception {
        String body = mvc.perform(get("/api/v1/posts" + query).with(as(who))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.data[*].postId");
    }

    private String field(MemberEntity who, long postId, String name) throws Exception {
        String body = mvc.perform(get("/api/v1/posts?includeFull=true").with(as(who))).andReturn().getResponse().getContentAsString();
        List<Object> v = JsonPath.read(body, "$.data[?(@.postId==" + postId + ")]." + name);
        return v.isEmpty() ? null : String.valueOf(v.get(0));
    }

    private int seatAlerts(long receiver) throws InterruptedException {
        int n = 0;
        for (int i = 0; i < 50 && n == 0; i++) {
            n = jdbc.queryForObject("select count(*) from notification where receiver_id=? and type='SEAT_OPENED'", Integer.class, receiver);
            if (n == 0) Thread.sleep(100);
        }
        return n;
    }

    @Test
    void fullPostIsListedOnlyWhenAskedAndCanBeSubscribed() throws Exception {
        var a = member("작성"); var b = member("B"); var c = member("C");
        // 모집 중인 공고는 한 사람당 1개(#461). 모집 중 공고는 다른 사람이 올린다(a의 마감 공고가 다시 열려야 하므로)
        var open = recruit(member("다른작성"), 3);
        var full = recruit(a, 1);
        mvc.perform(post("/api/v1/participate/{id}", full.getId()).with(as(b))).andExpect(status().isOk()); // 다 차서 마감
        var expired = recruit(a, 2);
        jdbc.update("update post set status='CLOSED', close_reason='EXPIRED' where id=?", expired.getId());
        var past = recruit(a, 1);
        jdbc.update("update post set status='CLOSED', close_reason='FULL', meeting_at=? where id=?", seoulNow().minusHours(1), past.getId());

        // 값을 안 주면 예전처럼 모집 중만
        var plain = listIds(c, "");
        assertTrue(plain.contains(open.getId().intValue()));
        assertFalse(plain.contains(full.getId().intValue()));

        // includeFull=true: 다시 열릴 수 있는 마감 공고만 모집 중 공고 뒤에 붙는다
        var withFull = listIds(c, "?includeFull=true");
        assertTrue(withFull.contains(full.getId().intValue()));
        assertFalse(withFull.contains(expired.getId().intValue()), "기간 만료로 마감된 공고는 다시 열리지 않는다");
        assertFalse(withFull.contains(past.getId().intValue()), "만날 시간이 지난 공고는 뺀다");
        assertTrue(withFull.indexOf(open.getId().intValue()) < withFull.indexOf(full.getId().intValue()), "모집 중 공고가 먼저");
        assertEquals("CLOSED", field(c, full.getId(), "status"));
        assertEquals("FULL", field(c, full.getId(), "closeReason"));
        assertEquals("true", field(b, full.getId(), "joinedByMe"));

        // 마감 공고에서 빈자리 알림을 켜면, 참여자가 모두 나가 다시 모집할 때 알림이 온다
        mvc.perform(post("/api/v1/subscribe/{id}", full.getId()).with(as(c))).andExpect(status().isOk());
        assertEquals("true", field(c, full.getId(), "subscribedByMe"));
        assertEquals("false", field(c, full.getId(), "subscriptionEnded"));
        mvc.perform(delete("/api/v1/participate/{id}", full.getId()).with(as(b))).andExpect(status().isNoContent());
        assertEquals(1, seatAlerts(c.getId()));
    }

    @Test
    void completedFullPostIsNotListed() throws Exception {
        var a = member("작성"); var b = member("B"); var c = member("C");
        var full = recruit(a, 1);
        mvc.perform(post("/api/v1/participate/{id}", full.getId()).with(as(b))).andExpect(status().isOk());
        assertTrue(listIds(c, "?includeFull=true").contains(full.getId().intValue()));
        jdbc.update("update post set status='COMPLETED' where id=?", full.getId());
        assertFalse(listIds(c, "?includeFull=true").contains(full.getId().intValue()), "확정된 약속은 다시 열리지 않는다");
    }
}
