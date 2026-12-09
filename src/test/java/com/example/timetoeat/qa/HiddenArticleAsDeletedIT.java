package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleTag;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;
import java.util.function.LongFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 관리자가 숨긴 글은 글쓴이가 아닌 회원에게 지운 글과 똑같이 보인다(TimeToEat#633).
 * 글 번호로 부르는 경로마다 숨긴 글과 지운 글의 상태 코드·오류 코드가 같은지 본다.
 * 글쓴이 동작(#629 의 ARTICLE_HIDDEN 포함)과 관리자 경로는 그대로다.
 */
@AutoConfigureMockMvc
class HiddenArticleAsDeletedIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;
    @Autowired ArticleTagRepository tags;
    @Autowired ObjectMapper json;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), m.getRole()));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private MemberEntity admin(String name) {
        var m = member(name);
        jdbc.update("update member set role='ROLE_ADMIN' where id=?", m.getId());
        return members.findById(m.getId()).orElseThrow();
    }

    private long article(MemberEntity author, MemberEntity tagged) {
        Article a = articles.save(Article.builder().author(author)
                .imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build());
        tags.save(ArticleTag.of(tagged, a));
        return a.getId();
    }

    private long comment(long articleId, MemberEntity writer) throws Exception {
        mvc.perform(post("/api/v1/articles/" + articleId + "/comments").with(as(writer)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"맛있겠다\"}"))
                .andExpect(status().isCreated());
        return jdbc.queryForObject("select max(id) from article_comment where article_id=? and author_id=?",
                Long.class, articleId, writer.getId());
    }

    private void report(MemberEntity reporter, String type, long id) throws Exception {
        mvc.perform(post("/api/v1/reports").with(as(reporter)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"" + type + "\",\"targetId\":" + id + ",\"reason\":\"SPAM\"}"))
                .andExpect(status().isCreated());
    }

    private long tagId(long articleId, MemberEntity tagged) {
        return jdbc.queryForObject("select id from article_tag where article_id=? and tagged_member_id=?",
                Long.class, articleId, tagged.getId());
    }

    /** 상태 코드와 오류 코드("-" 면 본문에 code 없음). */
    private String outcome(MockHttpServletRequestBuilder req, MemberEntity who) throws Exception {
        MockHttpServletResponse res = mvc.perform(req.with(as(who)).with(csrf())).andReturn().getResponse();
        String body = res.getContentAsString();
        String code = "-";
        if (body != null && body.startsWith("{")) {
            JsonNode n = json.readTree(body);
            if (n.hasNonNull("code")) code = n.get("code").asText();
        }
        return res.getStatus() + " " + code;
    }

    private static MockHttpServletRequestBuilder jsonBody(MockHttpServletRequestBuilder b, String body) {
        return b.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    /** 숨긴 글과 지운 글에 같은 요청을 보내 응답이 같은지 보고, 그 응답을 돌려준다. */
    private String sameAsDeleted(String name, MemberEntity who, long hidden, long deleted,
                                 LongFunction<MockHttpServletRequestBuilder> req) throws Exception {
        String h = outcome(req.apply(hidden), who);
        String d = outcome(req.apply(deleted), who);
        assertEquals(d, h, name + " — 숨긴 글과 지운 글의 응답이 다름");
        return h;
    }

    @Test
    void nonAuthorCannotTellHiddenFromDeleted() throws Exception {
        var adm = admin("운영자F7");
        var author = member("한도윤");
        var friend = member("오하린");
        var tagged = member("문시우");
        befriend(author, friend);
        befriend(author, tagged);
        long hidden = article(author, tagged);
        long deleted = article(author, tagged);
        long friendCommentH = comment(hidden, friend), friendCommentD = comment(deleted, friend);
        long taggedCommentH = comment(hidden, tagged), taggedCommentD = comment(deleted, tagged);
        long tagH = tagId(hidden, tagged), tagD = tagId(deleted, tagged);
        // 숨기기 전에 친구가 이미 신고해 둔 글(다시 신고하면 409 대신 지운 글과 같은 404 여야 한다)
        report(friend, "ARTICLE", hidden);
        report(friend, "ARTICLE", deleted);

        mvc.perform(patch("/api/v1/admin/articles/" + hidden + "/status").with(as(adm)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":true,\"reason\":\"운영정책 위반\"}"))
                .andExpect(status().isOk());
        mvc.perform(delete("/api/v1/articles/" + deleted).with(as(author)).with(csrf())).andExpect(status().isNoContent());

        // 친구·태그된 회원·관리자(앱 경로로는 글쓴이가 아닌 회원)
        for (var who : new MemberEntity[]{friend, tagged, adm}) {
            assertEquals("404 ARTICLE_NOT_FOUND", sameAsDeleted("상세", who, hidden, deleted, id -> get("/api/v1/articles/" + id)));
            sameAsDeleted("댓글 목록", who, hidden, deleted, id -> get("/api/v1/articles/" + id + "/comments"));
            assertEquals("404 ARTICLE_NOT_FOUND", sameAsDeleted("태그 목록", who, hidden, deleted, id -> get("/api/v1/articles/" + id + "/tags")));
            sameAsDeleted("내 피드에서 숨기기", who, hidden, deleted, id -> post("/api/v1/articles/" + id + "/hide"));
            sameAsDeleted("숨기기 취소", who, hidden, deleted, id -> delete("/api/v1/articles/" + id + "/hide"));
            sameAsDeleted("공개 범위", who, hidden, deleted,
                    id -> jsonBody(patch("/api/v1/articles/" + id + "/visibility"), "{\"visibility\":\"PRIVATE\"}"));
            sameAsDeleted("글 고치기", who, hidden, deleted, id -> jsonBody(put("/api/v1/articles/" + id),
                    "{\"version\":0,\"imageUrl\":\"https://cdn.example.invalid/x.png\",\"mealTime\":\"12:00:00\",\"taggedMemberIds\":[]}"));
            sameAsDeleted("글 지우기", who, hidden, deleted, id -> delete("/api/v1/articles/" + id));
            sameAsDeleted("메뉴 후보 보기", who, hidden, deleted, id -> get("/api/v1/articles/" + id + "/meal-suggestion"));
            sameAsDeleted("메뉴 고르기", who, hidden, deleted,
                    id -> jsonBody(put("/api/v1/articles/" + id + "/meal-suggestion"), "{\"code\":null}"));
            sameAsDeleted("좋아요 PUT", who, hidden, deleted, id -> put("/api/v1/articles/" + id + "/like"));
            sameAsDeleted("좋아요 DELETE", who, hidden, deleted, id -> delete("/api/v1/articles/" + id + "/like"));
            sameAsDeleted("좋아요 토글", who, hidden, deleted, id -> post("/api/v1/articles/" + id + "/like"));
            sameAsDeleted("댓글 쓰기", who, hidden, deleted,
                    id -> jsonBody(post("/api/v1/articles/" + id + "/comments"), "{\"content\":\"안녕\"}"));
            sameAsDeleted("글 신고", who, hidden, deleted,
                    id -> jsonBody(post("/api/v1/reports"), "{\"targetType\":\"ARTICLE\",\"targetId\":" + id + ",\"reason\":\"SPAM\"}"));
        }

        // 내 댓글 고치기·지우기(친구), 남의 댓글 신고(친구가 태그된 회원 댓글을)
        assertEquals("404 ARTICLE_NOT_FOUND", sameAsDeleted("내 댓글 고치기", friend, hidden, deleted, id -> jsonBody(
                patch("/api/v1/articles/" + id + "/comments/" + (id == hidden ? friendCommentH : friendCommentD)),
                "{\"content\":\"고침\"}")));
        assertEquals("404 REPORT_TARGET_NOT_FOUND", sameAsDeleted("댓글 신고", friend, hidden, deleted, id -> jsonBody(post("/api/v1/reports"),
                "{\"targetType\":\"COMMENT\",\"targetId\":" + (id == hidden ? taggedCommentH : taggedCommentD) + ",\"reason\":\"SPAM\"}")));
        assertEquals("404 COMMENT_NOT_FOUND", sameAsDeleted("내 댓글 지우기", friend, hidden, deleted,
                id -> delete("/api/v1/articles/comments/" + (id == hidden ? friendCommentH : friendCommentD))));

        // 태그된 회원의 태그 수락·거절·풀기
        assertEquals("404 TAG_NOT_FOUND", sameAsDeleted("태그 수락", tagged, hidden, deleted,
                id -> post("/api/v1/article-tags/" + (id == hidden ? tagH : tagD) + "/accept")));
        sameAsDeleted("태그 거절", tagged, hidden, deleted, id -> post("/api/v1/article-tags/" + (id == hidden ? tagH : tagD) + "/reject"));
        sameAsDeleted("태그 풀기", tagged, hidden, deleted, id -> delete("/api/v1/article-tags/" + (id == hidden ? tagH : tagD)));

        // 아무것도 바뀌지 않았다
        assertEquals(0, jdbc.queryForObject("select count(*) from article_feed_hide where article_id=?", Integer.class, hidden));
        assertEquals("PENDING", jdbc.queryForObject("select status from article_tag where id=?", String.class, tagH));
        assertEquals(1, jdbc.queryForObject("select count(*) from report where target_type='ARTICLE' and target_id=?", Integer.class, hidden));
        assertEquals("맛있겠다", jdbc.queryForObject("select content from article_comment where id=?", String.class, friendCommentH));

        // 글쓴이는 그대로: 상세·댓글 목록만 ARTICLE_HIDDEN, 태그 목록·메뉴 후보는 보고 공개 범위·고치기·지우기도 한다
        assertEquals("404 ARTICLE_HIDDEN", outcome(get("/api/v1/articles/" + hidden), author));
        assertEquals("404 ARTICLE_HIDDEN", outcome(get("/api/v1/articles/" + hidden + "/comments"), author));
        assertEquals("200", outcome(get("/api/v1/articles/" + hidden + "/tags"), author).split(" ")[0]);
        assertEquals("400 CANNOT_HIDE_OWN_ARTICLE", outcome(post("/api/v1/articles/" + hidden + "/hide"), author));
        assertEquals("404 ARTICLE_NOT_FOUND", outcome(put("/api/v1/articles/" + hidden + "/like"), author));
        assertEquals("204", outcome(jsonBody(patch("/api/v1/articles/" + hidden + "/visibility"), "{\"visibility\":\"FRIENDS\"}"), author).split(" ")[0]);
        assertEquals("204", outcome(delete("/api/v1/articles/comments/" + taggedCommentH), author).split(" ")[0]);
        assertEquals("204", outcome(delete("/api/v1/article-tags/" + tagH), author).split(" ")[0]);
        assertEquals("WITHDRAWN", jdbc.queryForObject("select status from article_tag where id=?", String.class, tagH));

        // 관리자 화면은 숨긴 글을 그대로 보고, 숨김을 풀면 친구가 다시 본다
        mvc.perform(patch("/api/v1/admin/articles/" + hidden + "/status").with(as(adm)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":false,\"reason\":\"재검토\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.hidden").value(false));
        mvc.perform(get("/api/v1/articles/" + hidden + "/tags").with(as(friend))).andExpect(status().isOk());
        mvc.perform(post("/api/v1/articles/" + hidden + "/hide").with(as(friend)).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(jsonBody(patch("/api/v1/articles/" + hidden + "/comments/" + friendCommentH), "{\"content\":\"고침\"}")
                .with(as(friend)).with(csrf())).andExpect(status().isOk());

        assertEquals("204", outcome(delete("/api/v1/articles/" + hidden), author).split(" ")[0]);
    }

    @Test
    void authorOnlyActionsAnswer403OnlyToViewers() throws Exception {
        var author = member("서지안");
        var friend = member("임도하");
        var stranger = member("백서윤");
        befriend(author, friend);
        long art = article(author, friend);
        // 보이는 남의 글은 그대로 403. 볼 수 없는 글은 없는 글과 같은 404.
        assertEquals("403 NO_PERMISSION", outcome(delete("/api/v1/articles/" + art), friend));
        assertEquals("404 ARTICLE_NOT_FOUND", outcome(delete("/api/v1/articles/" + art), stranger));
        assertEquals("403 NO_PERMISSION", outcome(get("/api/v1/articles/" + art + "/meal-suggestion"), friend));
        assertEquals("404 ARTICLE_NOT_FOUND", outcome(get("/api/v1/articles/" + art + "/meal-suggestion"), stranger));
    }
}
