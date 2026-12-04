package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.RestaurantSnapshot;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** F19·#485: 피드 요약 항목에 restaurant(장소 ID·링크·검색어·사용자가 쓴 이름)가 붙는다. 카카오 이름·주소·좌표는 없다. */
@AutoConfigureMockMvc
class FeedRestaurantShapeIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    @Test
    void feedSummaryCarriesTheRestaurantObject() throws Exception {
        var author = member("작성자");
        articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/a.png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).build());
        articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/b.png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON)
                .restaurant(RestaurantSnapshot.builder().placeId("1000001")
                        .placeUrl("https://place.map.kakao.com/1000001").query("검증 식당").label("우리 단골").build())
                .build());
        mvc.perform(get("/api/v1/articles/by-author/" + author.getId()).with(as(author.getId())))
                .andExpect(status().isOk())
                // 최신순: 식당 있는 글이 먼저
                .andExpect(jsonPath("$.content[0].restaurantName").value("우리 단골"))
                .andExpect(jsonPath("$.content[0].restaurant.placeId").value("1000001"))
                .andExpect(jsonPath("$.content[0].restaurant.placeUrl").value("https://place.map.kakao.com/1000001"))
                .andExpect(jsonPath("$.content[0].restaurant.query").value("검증 식당"))
                .andExpect(jsonPath("$.content[0].restaurant.label").value("우리 단골"))
                .andExpect(jsonPath("$.content[0].restaurant.placeName").doesNotExist())
                .andExpect(jsonPath("$.content[0].restaurant.x").doesNotExist())
                // 식당 없는 글은 restaurant 가 null 이고 restaurantName 도 null
                .andExpect(jsonPath("$.content[1].restaurant").doesNotExist())
                .andExpect(jsonPath("$.content[1].restaurantName").doesNotExist());
    }

    /** #262: 홈 피드(F09)도 같은 요약 응답을 쓴다. 이름을 안 썼으면 restaurantName 은 없고 화면이 query 로 다시 찾는다. */
    @Test
    void homeFeedCarriesTheRestaurantObject() throws Exception {
        var me = member("나");
        articles.save(Article.builder().author(me).imageUrl("https://cdn.example.invalid/h.png")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON)
                .restaurant(RestaurantSnapshot.builder().placeId("2000002")
                        .placeUrl("https://place.map.kakao.com/2000002").query("홈 식당").build())
                .build());
        mvc.perform(get("/api/v1/articles/home").with(as(me.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].restaurantName").doesNotExist())
                .andExpect(jsonPath("$.content[0].restaurant.placeId").value("2000002"))
                .andExpect(jsonPath("$.content[0].restaurant.query").value("홈 식당"));
    }
}
