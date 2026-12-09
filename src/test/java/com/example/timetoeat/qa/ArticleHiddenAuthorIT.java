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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 운영자가 숨긴 글(TimeToEat#629). 글쓴이에게만 ARTICLE_HIDDEN 으로 숨김 사실을 알리고,
 * 다른 회원에게는 지금처럼 ARTICLE_NOT_FOUND 로 답한다. 상태는 둘 다 404.
 */
@AutoConfigureMockMvc
class ArticleHiddenAuthorIT extends QaIntegrationSupport {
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

    private long article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/" + UUID.randomUUID() + ".png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();
    }

    private void expect404(String path, MemberEntity viewer, String code) throws Exception {
        mvc.perform(get(path).with(as(viewer)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value(code));
    }

    @Test
    void onlyAuthorLearnsArticleIsHidden() throws Exception {
        var adm = admin("운영자");
        var author = member("한지우");
        var friend = member("오세린");
        var stranger = member("문태오");
        befriend(author, friend);
        long art = article(author);

        mvc.perform(post("/api/v1/reports").with(as(friend)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetType\":\"ARTICLE\",\"targetId\":" + art + ",\"reason\":\"SPAM\"}"))
                .andExpect(status().isCreated());
        long report = jdbc.queryForObject("select max(id) from report where reporter_id=?", Long.class, friend.getId());
        mvc.perform(post("/api/v1/admin/reports/" + report + "/resolve").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"HIDE_CONTENT\",\"note\":\"광고 글\",\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.target.hidden").value(true));

        // 글쓴이: 상세와 댓글 목록 모두 ARTICLE_HIDDEN(상태는 404 그대로)
        mvc.perform(get("/api/v1/articles/" + art).with(as(author)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("ARTICLE_HIDDEN"))
                .andExpect(jsonPath("$.message").value("운영정책에 따라 숨겨진 글입니다."))
                .andExpect(jsonPath("$.data").doesNotExist());
        expect404("/api/v1/articles/" + art + "/comments", author, "ARTICLE_HIDDEN");

        // 친구·모르는 사람·관리자(글쓴이 아님)는 없는 글과 구분할 수 없다
        for (var viewer : new MemberEntity[]{friend, stranger, adm}) {
            expect404("/api/v1/articles/" + art, viewer, "ARTICLE_NOT_FOUND");
            expect404("/api/v1/articles/" + art + "/comments", viewer, "ARTICLE_NOT_FOUND");
        }
        // 정말 없는 글은 글쓴이에게도 ARTICLE_NOT_FOUND
        expect404("/api/v1/articles/" + (art + 100_000), author, "ARTICLE_NOT_FOUND");

        // 관리자 화면은 그대로: 신고 상세에서 숨김 상태를 본다
        mvc.perform(get("/api/v1/admin/reports/" + report).with(as(adm))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.target.exists").value(true))
                .andExpect(jsonPath("$.data.target.hidden").value(true));

        // 복구하면 글쓴이와 친구 모두 다시 본다
        mvc.perform(patch("/api/v1/admin/articles/" + art + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"hidden\":false,\"reason\":\"재검토 결과 문제 없음\"}")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hidden").value(false));
        mvc.perform(get("/api/v1/articles/" + art).with(as(author))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/articles/" + art).with(as(friend))).andExpect(status().isOk());
        mvc.perform(get("/api/v1/articles/" + art + "/comments").with(as(author))).andExpect(status().isOk());
    }

    @Test
    void directHideAlsoTellsOnlyAuthor() throws Exception {
        var adm = admin("운영자2");
        var author = member("서다인");
        var friend = member("임건우");
        befriend(author, friend);
        long art = article(author);
        mvc.perform(patch("/api/v1/admin/articles/" + art + "/status").with(as(adm)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"hidden\":true,\"reason\":\"운영정책 위반\"}")).andExpect(status().isOk());

        expect404("/api/v1/articles/" + art, author, "ARTICLE_HIDDEN");
        expect404("/api/v1/articles/" + art, friend, "ARTICLE_NOT_FOUND");
    }
}
