package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.post.application.service.PostExpirySweeper;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** V-05: 처리가 끝난 승인제 신청의 '참가 신청이 왔어요' 알림은 읽음으로 바뀐다. */
@AutoConfigureMockMvc
class JoinRequestNoticeSettleIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired PostExpirySweeper sweeper;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private int unreadRequests(MemberEntity host) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type='JOIN_REQUESTED' and is_read=false",
                Integer.class, host.getId());
    }

    private int waitUnread(MemberEntity host, int want) throws InterruptedException {
        int n = 0;
        for (int i = 0; i < 50; i++) {
            n = unreadRequests(host);
            if (n == want) return n;
            Thread.sleep(100);
        }
        return n;
    }

    private long approvalPost(MemberEntity host) {
        var p = openPost(host, 3);
        jdbc.update("update post set approval_required = true where id=?", p.getId());
        return p.getId();
    }

    @Test
    void rejectedRequestNoticeIsRead() throws Exception {
        var host = member("한지우"); var seojun = member("윤서준"); var yerin = member("강예린");
        long p = approvalPost(host);
        mvc.perform(post("/api/v1/participate/{id}", p).with(as(seojun))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/participate/{id}", p).with(as(yerin))).andExpect(status().isOk());
        assertEquals(2, waitUnread(host, 2));
        long r = jdbc.queryForObject("select id from participation_request where post_id=? and member_id=?", Long.class, p, seojun.getId());
        mvc.perform(post("/api/v1/posts/{p}/requests/{r}/reject", p, r).with(as(host))).andExpect(status().isOk());
        assertEquals(1, waitUnread(host, 1)); // 아직 처리 안 한 예린 신청은 그대로
    }

    @Test
    void expiredPostRequestNoticesAreRead() throws Exception {
        var host = member("최수아"); var doyun = member("김도윤");
        long p = approvalPost(host);
        mvc.perform(post("/api/v1/participate/{id}", p).with(as(doyun))).andExpect(status().isOk());
        assertEquals(1, waitUnread(host, 1));
        jdbc.update("update post set expired_at = ? where id=?", LocalDateTime.now().minusMinutes(1), p);
        sweeper.sweep();
        assertEquals(0, waitUnread(host, 0));
    }
}
