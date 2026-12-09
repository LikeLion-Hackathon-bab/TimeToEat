package com.example.timetoeat.qa.perf;

import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 빈자리 알림을 켠 마감 공고가 끝났는지(subscriptionEnded) 보려고 공고마다 확정 약속을 세지 않는지 본다(#647).
 * 예전에는 구독한 마감 공고 1개에 SQL 6개, 6개에 11개였다.
 */
@AutoConfigureMockMvc
@Import(StatementCounter.Config.class)
class SubscribedPostQueryCountIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long fullPost(String tag) {
        var owner = member("주인" + tag);
        var p = savePost(owner, 2, Status.CLOSED, LocalDateTime.now().minusMinutes(5), LocalDateTime.now().plusDays(1));
        jdbc.update("update post set close_reason = 'FULL' where id = ?", p.getId());
        jdbc.update("insert into participation (post_id, member_id) values (?, ?)", p.getId(), member("참여" + tag).getId());
        return p.getId();
    }

    private int listSql(int subscribedFull) throws Exception {
        var me = member("구독자" + subscribedFull);
        for (int i = 0; i < subscribedFull; i++)
            jdbc.update("insert into subscription (post_id, member_id) values (?, ?)", fullPost(subscribedFull + "_" + i), me.getId());
        StatementCounter.reset();
        mvc.perform(get("/api/v1/posts?includeFull=true").with(as(me.getId()))).andExpect(status().isOk());
        return StatementCounter.count();
    }

    @Test
    void 구독한_마감_공고가_늘어도_공고_목록_SQL_은_같다() throws Exception {
        int one = listSql(1);
        int six = listSql(6);
        System.out.println("SUBSCRIBED-POST-SQL 1=" + one + " 6=" + six);
        assertThat(six).isEqualTo(one);
    }

    @Test
    void 확정_약속이_생긴_마감_공고만_구독이_끝난다() throws Exception {
        var me = member("상세구독자");
        long open = fullPost("열림");
        long confirmed = fullPost("확정");
        jdbc.update("insert into confirmed_meeting (post_id, restaurant) values (?, '김밥집')", confirmed);
        for (long id : new long[]{open, confirmed})
            jdbc.update("insert into subscription (post_id, member_id) values (?, ?)", id, me.getId());

        mvc.perform(get("/api/v1/posts/{id}", open).with(as(me.getId())))
                .andExpect(jsonPath("$.data.subscribedByMe").value(true))
                .andExpect(jsonPath("$.data.subscriptionEnded").value(false));
        mvc.perform(get("/api/v1/posts/{id}", confirmed).with(as(me.getId())))
                .andExpect(jsonPath("$.data.subscribedByMe").value(true))
                .andExpect(jsonPath("$.data.subscriptionEnded").value(true));
        // 목록에는 확정 약속이 있는 공고가 빠지고, 남은 마감 공고는 아직 끝나지 않았다
        mvc.perform(get("/api/v1/posts?includeFull=true").with(as(me.getId())))
                .andExpect(jsonPath("$.data[?(@.postId==" + open + ")].subscriptionEnded").value(false))
                .andExpect(jsonPath("$.data[?(@.postId==" + confirmed + ")]").isEmpty());
    }
}
