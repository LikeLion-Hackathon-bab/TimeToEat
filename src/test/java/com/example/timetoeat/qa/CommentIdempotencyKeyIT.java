package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 댓글 작성에 Idempotency-Key 헤더가 있으면 같은 사람의 같은 키로는 댓글이 한 번만 생긴다.
 * 응답을 못 받은 앱이 다시 보내도, 같은 요청이 동시에 와도 1건이고 글쓴이 알림·댓글 수도 1번이다.
 * 같은 키를 다른 글·다른 부모에 쓰면 422. 키가 없으면 예전처럼 요청마다 댓글이 생긴다.
 */
class CommentIdempotencyKeyIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private long article(MemberEntity author) throws Exception {
        mvc.perform(post("/api/v1/articles").with(as(author.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"imageUrl\":\"https://cdn.example.invalid/c.jpg\",\"mealTime\":\"12:30:00\",\"method\":\"CAMERA\"}"))
                .andExpect(status().isCreated());
        return jdbc.queryForObject("select max(id) from article where author_id=?", Long.class, author.getId());
    }

    private MockHttpServletRequestBuilder comment(long articleId, long me, Long parentId, String text, String key) {
        String parent = parentId == null ? "" : "\"parentCommentId\":" + parentId + ",";
        var req = post("/api/v1/articles/" + articleId + "/comments").with(as(me)).contentType(MediaType.APPLICATION_JSON)
                .content("{" + parent + "\"content\":\"" + text + "\"}");
        return key == null ? req : req.header("Idempotency-Key", key);
    }

    private long created(MockHttpServletRequestBuilder req) throws Exception {
        return Long.parseLong(mvc.perform(req).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }

    private int commentsOf(long articleId) {
        return jdbc.queryForObject("select count(*) from article_comment where article_id=?", Integer.class, articleId);
    }

    private int commentCount(long articleId) {
        return jdbc.queryForObject("select comment_count from article where id=?", Integer.class, articleId);
    }

    /** 알림은 커밋 뒤 따로 만든다. 잠깐 기다려 다 만들어진 뒤 센다. */
    private int noticesSettled(long receiver, String type) throws InterruptedException {
        int n = 0;
        for (int i = 0; i < 30; i++) {
            n = jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, receiver, type);
            if (n > 0) break;
            Thread.sleep(100);
        }
        Thread.sleep(500);
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, receiver, type);
    }

    private static String key() {
        return UUID.randomUUID().toString();
    }

    @Test
    void sameKeyTwiceMakesOneCommentOneNoticeAndTheSameResponse() throws Exception {
        var author = member("댓글글쓴이");
        var friend = member("다시보냄");
        befriend(author, friend);
        long a = article(author);
        String key = key();

        long first = created(comment(a, friend.getId(), null, "맛있겠다", key));
        // 앱이 응답을 못 받고 같은 키로 다시 보냄. 그사이 고쳤어도(내용이 달라도) 같은 댓글이다.
        long again = created(comment(a, friend.getId(), null, "맛있겠다!", key));

        assertEquals(first, again);
        assertEquals(1, commentsOf(a));
        assertEquals(1, commentCount(a));
        assertEquals(1, noticesSettled(author.getId(), "COMMENT_CREATED"));
    }

    @Test
    void replyWithTheSameKeyIsReplayedEvenWhenTheRequestNamedANestedReply() throws Exception {
        var author = member("답글글쓴이");
        var c = member("원댓글");
        var r = member("답글러");
        befriend(author, c);
        befriend(author, r);
        long a = article(author);
        long root = created(comment(a, c.getId(), null, "원댓글", null));
        long nested = created(comment(a, c.getId(), root, "원댓글에 답글", null));
        String key = key();

        // 답글에 단 답글은 원댓글 아래에 저장된다. 같은 요청(부모=nested)을 다시 보내도 같은 댓글이다
        long first = created(comment(a, r.getId(), nested, "답글의 답글", key));
        long again = created(comment(a, r.getId(), nested, "답글의 답글", key));
        assertEquals(first, again);
        assertEquals(3, commentsOf(a));
        assertEquals(3, commentCount(a));
    }

    @Test
    void sameKeyOnAnotherArticleOrParentIs422() throws Exception {
        var author = member("다른글글쓴이");
        var friend = member("키재사용");
        befriend(author, friend);
        long a = article(author);
        long b = article(author);
        String key = key();

        long first = created(comment(a, friend.getId(), null, "첫 댓글", key));
        mvc.perform(comment(b, friend.getId(), null, "다른 글", key))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.code").value("COMMENT_IDEMPOTENCY_KEY_REUSED"));
        // 같은 글이라도 부모가 다르면 다른 요청이다
        mvc.perform(comment(a, friend.getId(), first, "답글로", key))
                .andExpect(status().isUnprocessableContent());

        assertEquals(1, commentsOf(a));
        assertEquals(0, commentsOf(b));
    }

    @Test
    void keysAreScopedToTheCommenterAndOptional() throws Exception {
        var author = member("범위글쓴이");
        var x = member("가");
        var y = member("나");
        befriend(author, x);
        befriend(author, y);
        long a = article(author);
        String key = key();

        long ofX = created(comment(a, x.getId(), null, "가", key));
        long ofY = created(comment(a, y.getId(), null, "나", key));
        assertNotEquals(ofX, ofY, "다른 회원이 같은 키를 써도 서로의 댓글을 돌려받지 않는다");

        created(comment(a, x.getId(), null, "키 없음", null));
        created(comment(a, x.getId(), null, "키 없음", null));
        created(comment(a, x.getId(), null, "새 키", key()));
        assertEquals(5, commentsOf(a));
        assertEquals(5, commentCount(a));
    }

    @Test
    void malformedKeyIsRejected() throws Exception {
        var author = member("형식글쓴이");
        var friend = member("형식");
        befriend(author, friend);
        long a = article(author);
        mvc.perform(comment(a, friend.getId(), null, "짧음", "short")).andExpect(status().isBadRequest());
        mvc.perform(comment(a, friend.getId(), null, "공백", "has space in the key")).andExpect(status().isBadRequest());
        mvc.perform(comment(a, friend.getId(), null, "김", "k".repeat(65))).andExpect(status().isBadRequest());
        assertEquals(0, commentsOf(a));
    }

    @Test
    void concurrentRequestsWithTheSameKeyCreateOneComment() throws Exception {
        var author = member("동시글쓴이");
        var friend = member("동시");
        befriend(author, friend);
        long a = article(author);
        String key = key();
        int n = 6;
        var start = new CyclicBarrier(n);
        var pool = Executors.newFixedThreadPool(n);
        try {
            Callable<Long> call = () -> {
                start.await(10, TimeUnit.SECONDS);
                return created(comment(a, friend.getId(), null, "동시에", key));
            };
            List<Future<Long>> results = pool.invokeAll(java.util.Collections.nCopies(n, call), 60, TimeUnit.SECONDS);
            long first = results.get(0).get();
            for (Future<Long> r : results) assertEquals(first, r.get(), "모든 응답이 같은 댓글을 가리킨다");
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, commentsOf(a));
        assertEquals(1, commentCount(a));
        assertEquals(1, noticesSettled(author.getId(), "COMMENT_CREATED"));
    }
}
