package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleVisibility;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

/**
 * 내 홈 피드에서 글 숨기기(#348). 숨긴 사람 피드에서만 빠지고, 되돌릴 수 있다(실제 MySQL).
 */
@AutoConfigureMockMvc
class ArticleFeedHideIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private Article article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/h.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
    }

    private int hideRows(long articleId) {
        return jdbc.queryForObject("select count(*) from article_feed_hide where article_id=?", Integer.class, articleId);
    }

    @Test
    void hiddenOnlyFromMyFeedAndCanUndo() throws Exception {
        var author = member("김서준");
        var me = member("이하은");
        var other = member("박도현");
        befriend(author, me);
        befriend(author, other);
        long first = article(author).getId();
        long second = article(author).getId();

        mvc.perform(post("/api/v1/articles/" + first + "/hide").with(as(me)).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(post("/api/v1/articles/" + first + "/hide").with(as(me)).with(csrf())).andExpect(status().isNoContent());
        assertEquals(1, hideRows(first), "여러 번 눌러도 행 하나");

        mvc.perform(get("/api/v1/articles/home").with(as(me)))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].articleId").value(second))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/v1/articles/home").with(as(other))).andExpect(jsonPath("$.content.length()").value(2));
        mvc.perform(get("/api/v1/articles/home").with(as(author))).andExpect(jsonPath("$.content.length()").value(2));
        // 상세는 그대로 열리고 숨김 여부를 알려 준다(되돌리기 메뉴용)
        mvc.perform(get("/api/v1/articles/" + first).with(as(me)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.hiddenInMyFeed").value(true));
        mvc.perform(get("/api/v1/articles/" + first).with(as(other)))
                .andExpect(jsonPath("$.hiddenInMyFeed").value(false));
        assertEquals(0, jdbc.queryForObject("select count(*) from notification where receiver_id=?", Integer.class, author.getId()),
                "글쓴이에게 알리지 않음");

        mvc.perform(delete("/api/v1/articles/" + first + "/hide").with(as(me)).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/articles/" + first + "/hide").with(as(me)).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/articles/home").with(as(me))).andExpect(jsonPath("$.content.length()").value(2));
        assertEquals(0, hideRows(first));
    }

    @Test
    void cannotHideOwnOrInvisibleArticle() throws Exception {
        var author = member("최지우");
        var stranger = member("정유진");
        long id = article(author).getId();

        mvc.perform(post("/api/v1/articles/" + id + "/hide").with(as(author)).with(csrf()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("CANNOT_HIDE_OWN_ARTICLE"));
        mvc.perform(post("/api/v1/articles/" + id + "/hide").with(as(stranger)).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/articles/999999/hide").with(as(stranger)).with(csrf())).andExpect(status().isNotFound());
        assertEquals(0, hideRows(id));
    }

    @Test
    void deletingArticleRemovesHideRows() throws Exception {
        var author = member("한지호");
        var me = member("오세린");
        befriend(author, me);
        long id = article(author).getId();
        mvc.perform(post("/api/v1/articles/" + id + "/hide").with(as(me)).with(csrf())).andExpect(status().isNoContent());

        mvc.perform(delete("/api/v1/articles/" + id).with(as(author)).with(csrf())).andExpect(status().isNoContent());

        assertEquals(0, hideRows(id));
    }
}
