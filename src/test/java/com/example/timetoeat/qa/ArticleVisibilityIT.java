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

/**
 * 글 공개 범위(#347). 나만 보기(PRIVATE) 글은 글쓴이만 본다(실제 MySQL).
 * 친구 홈 피드·친구가 보는 밥그릇·상세·댓글·좋아요에서 빠지고, 글쓴이는 올린 뒤에도 바꿀 수 있다.
 */
@AutoConfigureMockMvc
class ArticleVisibilityIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;
    @Autowired ArticleTagRepository tags;

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long create(MemberEntity me, String extraJson) throws Exception {
        String location = mvc.perform(post("/api/v1/articles").with(as(me)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrl\":\"https://cdn.example.invalid/v.png\",\"mealTime\":\"12:00:00\",\"method\":\"CAMERA\"" + extraJson + "}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getHeader("Location");
        return Long.parseLong(location.substring(location.lastIndexOf('/') + 1));
    }

    private void setVisibility(MemberEntity who, long id, String v, int expected) throws Exception {
        mvc.perform(patch("/api/v1/articles/" + id + "/visibility").with(as(who)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"visibility\":\"" + v + "\"}"))
                .andExpect(status().is(expected));
    }

    @Test
    void defaultIsFriendsAndPrivateIsOnlyForAuthor() throws Exception {
        var author = member("김서준");
        var friend = member("이하은");
        befriend(author, friend);
        long shared = create(author, "");
        long mine = create(author, ",\"visibility\":\"PRIVATE\"");

        assertEquals("FRIENDS", jdbc.queryForObject("select visibility from article where id=?", String.class, shared));
        assertEquals("PRIVATE", jdbc.queryForObject("select visibility from article where id=?", String.class, mine));

        // 글쓴이: 홈·밥그릇·상세 모두 보임
        mvc.perform(get("/api/v1/articles/home").with(as(author)))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].articleId").value(mine))
                .andExpect(jsonPath("$.content[0].visibility").value("PRIVATE"));
        mvc.perform(get("/api/v1/articles/by-author/" + author.getId()).with(as(author)))
                .andExpect(jsonPath("$.content.length()").value(2));
        mvc.perform(get("/api/v1/articles/" + mine).with(as(author)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.visibility").value("PRIVATE"));

        // 친구: 친구 공개 글만
        mvc.perform(get("/api/v1/articles/home").with(as(friend)))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.content[0].articleId").value(shared))
                .andExpect(jsonPath("$.content[0].visibility").value("FRIENDS"))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/v1/articles/by-author/" + author.getId()).with(as(friend)))
                .andExpect(jsonPath("$.content.length()").value(1))
                .andExpect(jsonPath("$.totalElements").value(1));
        mvc.perform(get("/api/v1/articles/" + mine).with(as(friend))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/" + mine + "/comments").with(as(friend))).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/articles/" + mine + "/like").with(as(friend))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/articles/" + mine + "/comments").with(as(friend))
                .contentType(MediaType.APPLICATION_JSON).content("{\"content\":\"보여?\"}")).andExpect(status().isNotFound());
        assertEquals(0, jdbc.queryForObject("select count(*) from article_like where article_id=?", Integer.class, mine));
        assertEquals(0, jdbc.queryForObject("select count(*) from article_comment where article_id=?", Integer.class, mine));
    }

    @Test
    void authorChangesVisibilityAfterPosting() throws Exception {
        var author = member("박도현");
        var friend = member("최지우");
        befriend(author, friend);
        long id = create(author, "");
        mvc.perform(put("/api/v1/articles/" + id + "/like").with(as(friend))).andExpect(status().isOk());

        setVisibility(author, id, "PRIVATE", 204);
        mvc.perform(get("/api/v1/articles/" + id).with(as(friend))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/articles/home").with(as(friend))).andExpect(jsonPath("$.content.length()").value(0));
        assertEquals(1, jdbc.queryForObject("select like_count from article where id=?", Integer.class, id),
                "바꿔도 좋아요 수는 그대로");
        setVisibility(author, id, "PRIVATE", 204); // 다시 보내도 같다

        setVisibility(author, id, "FRIENDS", 204);
        mvc.perform(get("/api/v1/articles/" + id).with(as(friend)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.likedByMe").value(true));
    }

    @Test
    void onlyAuthorCanChangeVisibility() throws Exception {
        var author = member("정유진");
        var friend = member("한지호");
        var stranger = member("오세린");
        befriend(author, friend);
        long id = create(author, "");

        setVisibility(friend, id, "PRIVATE", 403);   // 보이지만 남의 글
        setVisibility(stranger, id, "PRIVATE", 404); // 볼 수 없는 글
        setVisibility(author, 999_999L, "PRIVATE", 404);
        setVisibility(author, id, "PUBLIC", 400);    // 없는 값
        mvc.perform(patch("/api/v1/articles/" + id + "/visibility").with(as(author)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isBadRequest());
        assertEquals("FRIENDS", jdbc.queryForObject("select visibility from article where id=?", String.class, id));
    }

    @Test
    void privateArticleCannotTagAndTaggedFriendLosesAccessWhenMadePrivate() throws Exception {
        var author = member("윤가람");
        var friend = member("서도윤");
        befriend(author, friend);

        mvc.perform(post("/api/v1/articles").with(as(author)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrl\":\"https://cdn.example.invalid/v.png\",\"mealTime\":\"12:00:00\",\"method\":\"CAMERA\","
                                + "\"visibility\":\"PRIVATE\",\"taggedMemberIds\":[" + friend.getId() + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("TAG_NOT_ALLOWED_PRIVATE"));
        assertEquals(0, jdbc.queryForObject("select count(*) from article where author_id=?", Integer.class, author.getId()));

        long id = create(author, ",\"taggedMemberIds\":[" + friend.getId() + "]");
        setVisibility(author, id, "PRIVATE", 204);
        mvc.perform(get("/api/v1/articles/" + id).with(as(friend))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/members/me/articles").param("type", "tagged").with(as(friend)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.content.length()").value(0)); // 내가 태그된 글 목록에서도 빠짐
        assertEquals(1, jdbc.queryForObject("select count(*) from article_tag where article_id=?", Integer.class, id),
                "태그 기록은 식사 기록 때문에 남김");
    }

    @Test
    void existingRowsWithoutValueAreFriends() {
        var author = member("이도아");
        Article a = articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/o.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
        assertEquals(ArticleVisibility.FRIENDS, a.getVisibility());
    }
}
