package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.UUID;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 친구 끊기(#324): DELETE /api/v1/friends/{memberId}.
 * 끊으면 양쪽 친구 목록·홈 피드·초대에서 바로 빠지고, 끊기 전 초대는 수락할 수 없다. 다시 추천 코드로 맺으면 돌아온다.
 */
@AutoConfigureMockMvc
class FriendUnlinkIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;
    @Autowired DataSource dataSource;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long post(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();
    }

    private int unlinkRows(MemberEntity a, MemberEntity b) {
        return jdbc.queryForObject("select count(*) from friend_unlink where member_low_id=? and member_high_id=?", Integer.class,
                Math.min(a.getId(), b.getId()), Math.max(a.getId(), b.getId()));
    }

    private long pendingInvitation(MemberEntity from, MemberEntity to) {
        jdbc.update("insert into invitation (inviter_id, invitee_id, message, status, created_at) values (?, ?, ?, 'PENDING', ?)",
                from.getId(), to.getId(), "점심", LocalDateTime.now());
        return jdbc.queryForObject("select max(id) from invitation where inviter_id=? and invitee_id=?", Long.class, from.getId(), to.getId());
    }

    @Test
    void unlinkRemovesFriendBothWaysFromListFeedAndInvitations() throws Exception {
        var a = member("김민준");
        var b = member("최서연");
        befriend(a, b);
        long bPost = post(b);
        long aPost = post(a);
        long pending = pendingInvitation(b, a); // 끊기 전에 B가 A에게 보낸 초대

        mvc.perform(get("/api/v1/friends/me/meals").with(as(a.getId())))
                .andExpect(jsonPath("$.data[*].memberId", hasItem(b.getId().intValue())));

        mvc.perform(delete("/api/v1/friends/" + b.getId()).with(as(a.getId())))
                .andExpect(status().isNoContent())
                .andExpect(content().string(""));
        assertEquals(1, unlinkRows(a, b));

        // 양쪽 친구 목록에서 빠진다
        mvc.perform(get("/api/v1/friends/me/meals").with(as(a.getId())))
                .andExpect(jsonPath("$.data[*].memberId", not(hasItem(b.getId().intValue()))));
        mvc.perform(get("/api/v1/friends/me/meals").with(as(b.getId())))
                .andExpect(jsonPath("$.data[*].memberId", not(hasItem(a.getId().intValue()))));
        // 양쪽 홈 피드에서 서로의 글이 빠진다
        mvc.perform(get("/api/v1/articles/home").with(as(a.getId())))
                .andExpect(jsonPath("$.content[*].articleId", not(hasItem((int) bPost))));
        mvc.perform(get("/api/v1/articles/home").with(as(b.getId())))
                .andExpect(jsonPath("$.content[*].articleId", not(hasItem((int) aPost))));
        // 새 초대는 400, 끊기 전 초대 수락은 403(거절은 된다)
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/invitations/send").with(as(a.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"inviteeId\":{\"id\":" + b.getId() + "},\"message\":\"밥\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("INVITATION_NOT_FRIEND"));
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/invitations/" + pending + "/accept").with(as(a.getId())))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("INVITATION_NO_LONGER_FRIEND"));
        assertEquals("PENDING", jdbc.queryForObject("select status from invitation where id=?", String.class, pending));
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/invitations/" + pending + "/reject").with(as(a.getId())))
                .andExpect(status().isOk());

        // 같은 요청을 다시 보내도(상대 쪽에서 보내도) 204, 행은 하나
        mvc.perform(delete("/api/v1/friends/" + b.getId()).with(as(a.getId()))).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/friends/" + a.getId()).with(as(b.getId()))).andExpect(status().isNoContent());
        assertEquals(1, unlinkRows(a, b));
    }

    @Test
    void notFriendSelfBadIdAndAnonymousAreRejectedWithoutRows() throws Exception {
        var a = member("박지윤");
        var stranger = member("강태민");
        mvc.perform(delete("/api/v1/friends/" + stranger.getId()).with(as(a.getId())))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("FRIEND_NOT_FOUND"));
        mvc.perform(delete("/api/v1/friends/" + a.getId()).with(as(a.getId()))).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/friends/0").with(as(a.getId()))).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/friends/abc").with(as(a.getId()))).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/v1/friends/" + stranger.getId())).andExpect(status().isUnauthorized());
        assertEquals(0, unlinkRows(a, stranger));
    }

    private String newCode(MemberEntity owner) throws Exception {
        var res = mvc.perform(MockMvcRequestBuilders.post("/api/v1/referrals").with(as(owner.getId()))).andExpect(status().isOk()).andReturn();
        return com.jayway.jsonpath.JsonPath.read(res.getResponse().getContentAsString(), "$.data.code");
    }

    @Test
    void codeMadeAfterUnlinkMakesThemFriendsAgain() throws Exception {
        var a = member("이소율");
        var b = member("정하준");
        befriend(a, b); // b가 a의 코드를 등록함. a는 아직 등록한 코드가 없다
        mvc.perform(delete("/api/v1/friends/" + a.getId()).with(as(b.getId()))).andExpect(status().isNoContent());
        assertEquals(1, unlinkRows(a, b));

        // 끊은 b가 새 코드를 만들어 나누고 a가 등록하면 다시 친구
        String code = newCode(b);
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/referrals/redeem").param("code", code).with(as(a.getId()))).andExpect(status().isNoContent());

        assertEquals(0, unlinkRows(a, b));
        mvc.perform(get("/api/v1/friends/me/meals").with(as(a.getId())))
                .andExpect(jsonPath("$.data[*].memberId", hasItem(b.getId().intValue())));
    }

    @Test
    void unlinkedSideCannotUndoWithACodeFromBeforeTheUnlink() throws Exception {
        var a = member("오지후");
        var b = member("배수아");
        befriend(a, b);
        String oldCode = newCode(b); // 끊기 전에 b가 만들어 둔(예: 단톡방에 올린) 코드
        mvc.perform(delete("/api/v1/friends/" + a.getId()).with(as(b.getId()))).andExpect(status().isNoContent());

        // 끊긴 a가 그 옛 코드를 등록하면 409. 코드·a의 등록 기회·쿠폰은 쓰이지 않는다
        mvc.perform(MockMvcRequestBuilders.post("/api/v1/referrals/redeem").param("code", oldCode).with(as(a.getId())))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REFERRAL_UNLINKED_PAIR"));
        assertEquals(1, unlinkRows(a, b));
        assertEquals(0, jdbc.queryForObject("select count(*) from referral_code where code=? and used_by_id is not null", Integer.class, oldCode));
        assertEquals(0, jdbc.queryForObject("select count(*) from referral_code where used_by_id=?", Integer.class, a.getId()));
        mvc.perform(get("/api/v1/friends/me/meals").with(as(a.getId())))
                .andExpect(jsonPath("$.data[*].memberId", not(hasItem(b.getId().intValue()))));
        mvc.perform(get("/api/v1/friends/me/meals").with(as(b.getId())))
                .andExpect(jsonPath("$.data[*].memberId", not(hasItem(a.getId().intValue()))));
    }

    @Test
    void sqlFileMatchesHibernateTableAndIsRepeatable() {
        jdbc.execute("drop table friend_unlink");
        var sql = new ResourceDatabasePopulator(new FileSystemResource("db/friend_unlink.sql"));
        sql.execute(dataSource);
        sql.execute(dataSource); // 두 번째는 아무 일도 없다
        var a = member("한지호");
        var b = member("서유나");
        befriend(a, b);
        assertDoesNotThrow(() -> mvc.perform(delete("/api/v1/friends/" + b.getId()).with(as(a.getId()))).andExpect(status().isNoContent()));
        assertEquals(1, unlinkRows(a, b));
    }
}
