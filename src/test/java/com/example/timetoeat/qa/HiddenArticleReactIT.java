package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 관리자가 숨긴 글에는 글쓴이도 좋아요·댓글·답글을 달거나 자기 댓글을 고치지 못한다(#636 의 글 고치기 금지와 같음).
 * 글쓴이에게는 ARTICLE_HIDDEN, 다른 회원에게는 지금처럼 ARTICLE_NOT_FOUND. 내 댓글 지우기는 그대로 된다.
 */
@AutoConfigureMockMvc
class HiddenArticleReactIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), m.getRole()));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private MemberEntity admin(String name) {
        var m = member(name);
        jdbc.update("update member set role='ROLE_ADMIN' where id=?", m.getId());
        return members.findById(m.getId()).orElseThrow();
    }

    private ResultActions send(MockHttpServletRequestBuilder req, MemberEntity who) throws Exception {
        return mvc.perform(req.with(as(who)).with(csrf()));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private long comment(long art, MemberEntity writer, String content) throws Exception {
        send(json(post("/api/v1/articles/" + art + "/comments"), "{\"content\":\"" + content + "\"}"), writer)
                .andExpect(status().isCreated());
        return jdbc.queryForObject("select max(id) from article_comment where article_id=? and author_id=?",
                Long.class, art, writer.getId());
    }

    private void setHidden(MemberEntity adm, long art, boolean hidden) throws Exception {
        send(json(patch("/api/v1/admin/articles/" + art + "/status"),
                "{\"hidden\":" + hidden + ",\"reason\":\"운영정책 위반\"}"), adm)
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.hidden").value(hidden));
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    /** 좋아요 세 가지, 댓글, 답글, 내 댓글 고치기를 모두 보내 같은 404 코드인지 본다. */
    private void expectAllBlocked(long art, MemberEntity who, long ownComment, long replyTo, String code) throws Exception {
        send(put("/api/v1/articles/" + art + "/like"), who).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(code));
        send(delete("/api/v1/articles/" + art + "/like"), who).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(code));
        send(post("/api/v1/articles/" + art + "/like"), who).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(code));
        send(json(post("/api/v1/articles/" + art + "/comments"), "{\"content\":\"숨긴 뒤 댓글\"}"), who)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(code));
        send(json(post("/api/v1/articles/" + art + "/comments"), "{\"content\":\"숨긴 뒤 답글\",\"parentCommentId\":" + replyTo + "}"), who)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(code));
        send(json(patch("/api/v1/articles/" + art + "/comments/" + ownComment), "{\"content\":\"숨긴 뒤 고침\"}"), who)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void nobodyCanReactToHiddenArticleUntilRestored() throws Exception {
        var adm = admin("운영자G1");
        var author = member("백서준");
        var friend = member("임다은");
        befriend(author, friend);
        long art = articles.save(Article.builder().author(author)
                .imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();
        long authorComment = comment(art, author, "내 댓글");
        long friendComment = comment(art, friend, "친구 댓글");
        send(put("/api/v1/articles/" + art + "/like"), author).andExpect(status().isOk());
        setHidden(adm, art, true);

        int likes = count("select like_count from article where id=?", art);
        int comments = count("select comment_count from article where id=?", art);
        int friendNotices = count("select count(*) from notification where receiver_id=?", friend.getId());

        // 글쓴이는 숨김 안내(ARTICLE_HIDDEN), 친구는 없는 글과 같은 404
        expectAllBlocked(art, author, authorComment, friendComment, "ARTICLE_HIDDEN");
        expectAllBlocked(art, friend, friendComment, authorComment, "ARTICLE_NOT_FOUND");

        // 아무것도 바뀌지 않았고 답글 알림도 가지 않았다
        assertEquals(likes, count("select like_count from article where id=?", art));
        assertEquals(1, count("select count(*) from article_like where article_id=?", art));
        assertEquals(comments, count("select comment_count from article where id=?", art));
        assertEquals(2, count("select count(*) from article_comment where article_id=?", art));
        assertEquals("내 댓글", jdbc.queryForObject("select content from article_comment where id=?", String.class, authorComment));
        assertEquals(friendNotices, count("select count(*) from notification where receiver_id=?", friend.getId()));

        // 지우기는 그대로 된다(내 댓글)
        send(delete("/api/v1/articles/comments/" + authorComment), author).andExpect(status().isNoContent());
        assertEquals(1, count("select count(*) from article_comment where article_id=?", art));

        // 숨김을 풀면 다시 된다
        setHidden(adm, art, false);
        send(delete("/api/v1/articles/" + art + "/like"), author).andExpect(status().isOk());
        send(json(post("/api/v1/articles/" + art + "/comments"), "{\"content\":\"다시 댓글\",\"parentCommentId\":" + friendComment + "}"), author)
                .andExpect(status().isCreated());
        send(json(patch("/api/v1/articles/" + art + "/comments/" + friendComment), "{\"content\":\"친구가 고침\"}"), friend)
                .andExpect(status().isOk());
        assertEquals(0, count("select like_count from article where id=?", art));
        assertEquals(2, count("select comment_count from article where id=?", art));
    }
}
