package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.dto.request.CreateCommentRequest;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * TX-3 회귀(실제 MySQL): 여러 회원이 같은 글에 동시에 좋아요·댓글을 해도 교착(1213)·500 없이 모두 저장되고 개수가 맞는다.
 * H2 는 외래키 공유 잠금을 잡지 않아 이 교착이 보이지 않으므로 MySQL 에서 돌린다.
 */
class ArticleConcurrentLikeCommentIT extends QaIntegrationSupport {
    private static final int USERS = 6;
    @Autowired ArticleCommandService service;
    @Autowired ArticleRepository articles;

    private Article article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/c.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
    }

    /** 글쓴이의 친구들. 좋아요와 댓글은 친구만 할 수 있다. */
    private List<MemberEntity> users(String prefix, MemberEntity author) {
        List<MemberEntity> list = new ArrayList<>();
        for (int i = 0; i < USERS; i++) { list.add(member(prefix + i)); befriend(author, list.get(i)); }
        return list;
    }

    /** 모두 같은 순간에 시작해서 각자 work 를 한다. 실패(예외)를 모아 돌려준다. */
    private List<Throwable> together(List<MemberEntity> who, Consumer<MemberEntity> work) throws Exception {
        var pool = Executors.newFixedThreadPool(who.size());
        var gate = new CountDownLatch(1);
        var futures = new ArrayList<Future<?>>();
        for (var m : who) futures.add(pool.submit(() -> { gate.await(); work.accept(m); return null; }));
        gate.countDown();
        var errors = new ArrayList<Throwable>();
        for (var f : futures) {
            try { f.get(30, TimeUnit.SECONDS); } catch (ExecutionException e) { errors.add(e.getCause()); }
        }
        pool.shutdown();
        return errors;
    }

    private int count(String sql, long id) { return jdbc.queryForObject(sql, Integer.class, id); }

    @RepeatedTest(3)
    void concurrentLikesFromDifferentMembersAllSucceed() throws Exception {
        var author = member("글쓴이");
        var a = article(author);
        var who = users("좋아요", author);

        var errors = together(who, m -> service.toggleLike(a.getId(), m.getId()));

        assertTrue(errors.isEmpty(), "동시 좋아요 실패: " + errors);
        assertEquals(USERS, count("select count(*) from article_like where article_id=?", a.getId()));
        assertEquals(USERS, count("select like_count from article where id=?", a.getId()));

        // 모두 동시에 취소해도 0 으로 맞는다
        errors = together(who, m -> service.toggleLike(a.getId(), m.getId()));
        assertTrue(errors.isEmpty(), "동시 취소 실패: " + errors);
        assertEquals(0, count("select count(*) from article_like where article_id=?", a.getId()));
        assertEquals(0, count("select like_count from article where id=?", a.getId()));
    }

    @RepeatedTest(3)
    void concurrentCommentsFromDifferentMembersAllSucceed() throws Exception {
        var author = member("글쓴이");
        var a = article(author);
        var who = users("댓글", author);

        var errors = together(who, m -> service.addComment(a.getId(), m.getId(),
                CreateCommentRequest.builder().content("맛있겠다").build()));

        assertTrue(errors.isEmpty(), "동시 댓글 실패: " + errors);
        assertEquals(USERS, count("select count(*) from article_comment where article_id=?", a.getId()));
        assertEquals(USERS, count("select comment_count from article where id=?", a.getId()));
    }
}
