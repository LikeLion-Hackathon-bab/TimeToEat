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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 관리자가 숨긴 글은 글쓴이도 고치거나 메뉴를 바꾸지 못한다(숨긴 댓글 고치기를 막는 규칙과 같음).
 * 관리자 신고 상세는 숨길 때의 사진을 그대로 보고, 숨김을 풀면 글쓴이가 다시 고칠 수 있다.
 */
@AutoConfigureMockMvc
class HiddenArticleEditIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;

    private static final String RESTAURANT = "{\"placeId\":\"321\",\"query\":\"광고 식당\",\"label\":\"광고 식당 본점\"}";

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), m.getUsername(), m.getEmail(), m.getRole()));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private MemberEntity admin(String name) {
        var m = member(name);
        jdbc.update("update member set role='ROLE_ADMIN' where id=?", m.getId());
        return members.findById(m.getId()).orElseThrow();
    }

    private static String photo(MemberEntity author, String name) {
        return "https://cdn.example.com/articles/" + author.getId() + "/" + name + ".jpg";
    }

    private long version(long id) {
        return jdbc.queryForObject("select version from article where id=?", Long.class, id);
    }

    private ResultActions edit(long id, MemberEntity who, String imageUrl, boolean withRestaurant) throws Exception {
        return mvc.perform(put("/api/v1/articles/" + id).with(as(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":" + version(id) + ",\"imageUrl\":\"" + imageUrl + "\",\"method\":\"CAMERA\","
                        + "\"mealTime\":\"12:00:00\",\"restaurant\":" + (withRestaurant ? RESTAURANT : "null") + ","
                        + "\"taggedMemberIds\":[]}"));
    }

    private ResultActions chooseMenu(long id, MemberEntity who) throws Exception {
        return mvc.perform(put("/api/v1/articles/" + id + "/meal-suggestion").with(as(who)).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"code\":\"04017001\"}"));
    }

    @Test
    void authorCannotChangeHiddenArticleUntilRestored() throws Exception {
        var adm = admin("운영자F8");
        var author = member("강하준");
        var friend = member("윤서아");
        befriend(author, friend);
        String original = photo(author, "orig-" + UUID.randomUUID());
        long art = articles.save(Article.builder().author(author).imageUrl(original)
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();

        mvc.perform(post("/api/v1/reports").with(as(friend)).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"targetType\":\"ARTICLE\",\"targetId\":" + art + ",\"reason\":\"SPAM\"}"))
                .andExpect(status().isCreated());
        long report = jdbc.queryForObject("select max(id) from report where reporter_id=?", Long.class, friend.getId());
        mvc.perform(post("/api/v1/admin/reports/" + report + "/resolve").with(as(adm)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"HIDE_CONTENT\",\"note\":\"광고 글\",\"version\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.target.hidden").value(true));
        long hiddenVersion = version(art);

        // 글쓴이: 사진 바꾸기, 식당만 바꾸기, 메뉴 고르기 모두 ARTICLE_HIDDEN(404). 상세 화면과 같은 안내가 뜬다
        edit(art, author, photo(author, "new"), true)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ARTICLE_HIDDEN"));
        edit(art, author, original, true)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ARTICLE_HIDDEN"));
        chooseMenu(art, author)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ARTICLE_HIDDEN"));
        // 친구는 지금처럼 없는 글과 같다
        edit(art, friend, original, true)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ARTICLE_NOT_FOUND"));
        chooseMenu(art, friend)
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("ARTICLE_NOT_FOUND"));

        // 아무것도 바뀌지 않았다
        assertEquals(original, jdbc.queryForObject("select image_url from article where id=?", String.class, art));
        assertNull(jdbc.queryForObject("select restaurant_label from article where id=?", String.class, art));
        assertNull(jdbc.queryForObject("select edited_at from article where id=?", Object.class, art));
        assertEquals(hiddenVersion, version(art));
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, art));
        assertEquals(0, jdbc.queryForObject("select count(*) from meal_suggestion where article_id=?", Integer.class, art));

        // 관리자 신고 상세는 숨길 때의 사진 그대로
        mvc.perform(get("/api/v1/admin/reports/" + report).with(as(adm))).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.target.hidden").value(true))
                .andExpect(jsonPath("$.data.target.imageUrl").value(original));

        // 숨김을 풀면 다시 고치고 메뉴를 고를 수 있다
        mvc.perform(patch("/api/v1/admin/articles/" + art + "/status").with(as(adm)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":false,\"reason\":\"재검토\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.hidden").value(false));
        edit(art, author, original, true).andExpect(status().isOk());
        assertEquals("광고 식당 본점", jdbc.queryForObject("select restaurant_label from article where id=?", String.class, art));
        chooseMenu(art, author).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CONFIRMED"));
        assertEquals(1, jdbc.queryForObject("select count(*) from meal_log where article_id=?", Integer.class, art));
    }

    @Test
    void authorCanStillViewMenuAndDeleteHiddenArticle() throws Exception {
        var adm = admin("운영자F8b");
        var author = member("조은호");
        long art = articles.save(Article.builder().author(author).imageUrl(photo(author, "x-" + UUID.randomUUID()))
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build()).getId();
        mvc.perform(patch("/api/v1/admin/articles/" + art + "/status").with(as(adm)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"hidden\":true,\"reason\":\"운영정책 위반\"}"))
                .andExpect(status().isOk());

        // 내용을 바꾸지 않는 일은 그대로: 메뉴 후보 보기, 나만 보기로 돌리기, 지우기
        mvc.perform(get("/api/v1/articles/" + art + "/meal-suggestion").with(as(author)))
                .andExpect(status().is2xxSuccessful());
        mvc.perform(patch("/api/v1/articles/" + art + "/visibility").with(as(author)).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"visibility\":\"PRIVATE\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(delete("/api/v1/articles/" + art).with(as(author)).with(csrf()))
                .andExpect(status().isNoContent());
    }
}
