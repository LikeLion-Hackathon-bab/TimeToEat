package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 좋아요는 상태를 정하는 요청(PUT 좋아요 / DELETE 취소)이라 몇 번 보내도 결과가 같다(실제 MySQL).
 * 빠른 더블탭이나 재시도가 동시에 들어와도 '좋아요' 1건, 개수 1 로 남는다.
 */
@AutoConfigureMockMvc
class ArticleLikeIdempotentIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired ArticleRepository articles;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** 글쓴이와 친구인 회원의 글. 좋아요는 친구만 누를 수 있다. */
    private long article(com.example.timetoeat.domain.member.entity.MemberEntity fan) {
        var author = member("글쓴이");
        befriend(author, fan);
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/l.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build()).getId();
    }

    private int likeRows(long id) { return jdbc.queryForObject("select count(*) from article_like where article_id=?", Integer.class, id); }
    private int likeCount(long id) { return jdbc.queryForObject("select like_count from article where id=?", Integer.class, id); }

    private List<Integer> together(int n, java.util.function.Supplier<RequestBuilder> req) throws Exception {
        var pool = Executors.newFixedThreadPool(n);
        var gate = new CountDownLatch(1);
        var fs = new ArrayList<Future<Integer>>();
        for (int i = 0; i < n; i++) fs.add(pool.submit(() -> { gate.await(); return mvc.perform(req.get()).andReturn().getResponse().getStatus(); }));
        gate.countDown();
        var out = new ArrayList<Integer>();
        for (var f : fs) out.add(f.get(30, TimeUnit.SECONDS));
        pool.shutdown();
        return out;
    }

    @Test
    void repeatedPutAndDeleteChangeNothing() throws Exception {
        var friend = member("팬");
        long a = article(friend);
        long fan = friend.getId();
        for (int i = 0; i < 2; i++) {
            mvc.perform(put("/api/v1/articles/" + a + "/like").with(as(fan)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.liked").value(true))
                    .andExpect(jsonPath("$.likeCount").value(1));
        }
        assertEquals(1, likeRows(a));
        for (int i = 0; i < 2; i++) {
            mvc.perform(delete("/api/v1/articles/" + a + "/like").with(as(fan)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.liked").value(false))
                    .andExpect(jsonPath("$.likeCount").value(0));
        }
        assertEquals(0, likeRows(a));
    }

    @RepeatedTest(3)
    void doubleTapAtTheSameMomentStaysLiked() throws Exception {
        var friend = member("더블탭");
        long a = article(friend);
        long fan = friend.getId();
        var statuses = together(4, () -> put("/api/v1/articles/" + a + "/like").with(as(fan)));
        assertEquals(List.of(200, 200, 200, 200), statuses);
        assertEquals(1, likeRows(a));
        assertEquals(1, likeCount(a));

        statuses = together(4, () -> delete("/api/v1/articles/" + a + "/like").with(as(fan)));
        assertEquals(List.of(200, 200, 200, 200), statuses);
        assertEquals(0, likeRows(a));
        assertEquals(0, likeCount(a));
    }
}
