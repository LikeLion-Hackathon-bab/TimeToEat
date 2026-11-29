package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleTag;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 식사 인증 글은 글쓴이, 글쓴이의 친구, 태그된 회원만 보고 좋아요·댓글을 남길 수 있다(실제 MySQL).
 * 친구가 아닌 회원이 글 번호를 직접 넣어 부르면 글이 없을 때와 같은 404, 남의 글 목록은 403.
 */
@AutoConfigureMockMvc
class ArticleFriendOnlyIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;
    @Autowired ArticleTagRepository tags;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private Article article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/f.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
    }

    private int rows(String table, long articleId) {
        return jdbc.queryForObject("select count(*) from " + table + " where article_id=?", Integer.class, articleId);
    }

    private String comment() { return "{\"content\":\"맛있겠다\"}"; }

    @Test
    void strangerCannotReadOrReact() throws Exception {
        var author = member("김서준");
        var stranger = member("이하은");
        long id = article(author).getId();

        mvc.perform(get("/api/v1/articles/" + id).with(as(stranger))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/" + id + "/comments").with(as(stranger))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/by-author/" + author.getId()).with(as(stranger))).andExpect(status().isForbidden());
        mvc.perform(put("/api/v1/articles/" + id + "/like").with(as(stranger))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/articles/" + id + "/like").with(as(stranger))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/articles/" + id + "/comments").with(as(stranger))
                .contentType(MediaType.APPLICATION_JSON).content(comment())).andExpect(status().isNotFound());

        assertEquals(0, rows("article_like", id));
        assertEquals(0, rows("article_comment", id));
        assertEquals(0, jdbc.queryForObject("select like_count + comment_count from article where id=?", Integer.class, id));
    }

    @Test
    void friendAndAuthorCanReadAndReact() throws Exception {
        var author = member("박도현");
        var friend = member("최지우");
        befriend(friend, author); // 누가 코드를 줬는지와 상관없이 친구다
        long id = article(author).getId();

        for (var who : new MemberEntity[]{author, friend}) {
            mvc.perform(get("/api/v1/articles/" + id).with(as(who))).andExpect(status().isOk());
            mvc.perform(get("/api/v1/articles/" + id + "/comments").with(as(who))).andExpect(status().isOk());
            mvc.perform(get("/api/v1/articles/by-author/" + author.getId()).with(as(who))).andExpect(status().isOk());
            mvc.perform(put("/api/v1/articles/" + id + "/like").with(as(who))).andExpect(status().isOk());
            mvc.perform(post("/api/v1/articles/" + id + "/comments").with(as(who))
                    .contentType(MediaType.APPLICATION_JSON).content(comment())).andExpect(status().is2xxSuccessful());
        }
        assertEquals(2, rows("article_like", id));
        assertEquals(2, rows("article_comment", id));
    }

    @Test
    void taggedMemberCanReadEvenAfterFriendshipIsGone() throws Exception {
        var author = member("정유진");
        var tagged = member("한지호");
        Article a = article(author);
        tags.save(ArticleTag.of(tagged, a));

        mvc.perform(get("/api/v1/articles/" + a.getId()).with(as(tagged))).andExpect(status().isOk());
        mvc.perform(put("/api/v1/articles/" + a.getId() + "/like").with(as(tagged))).andExpect(status().isOk());
        // 태그만으로 글쓴이의 다른 글 목록까지 열리지는 않는다
        mvc.perform(get("/api/v1/articles/by-author/" + author.getId()).with(as(tagged))).andExpect(status().isForbidden());
    }
}
