package com.example.timetoeat.qa.tx;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.meal.listener.MealStatusOnArticleCreatedListener;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 서로를 태그한 두 친구가 동시에 글을 올리면, 식사 상태를 글쓴이→태그 순으로 잠가 교착이 났다.
 * 회원 id 오름차순으로 잠그면 두 요청이 같은 순서로 줄을 선다.
 */
class MealStatusLockOrderIT extends QaIntegrationSupport {
    @Autowired MealStatusOnArticleCreatedListener listener;
    @Autowired MealStatusService meal;

    @Autowired ArticleRepository articles;

    private long article(com.example.timetoeat.domain.member.entity.MemberEntity author, long tagged) {
        Article a = articles.save(Article.builder().author(author).imageUrl("https://img.example/m.jpg")
                .mealDate(LocalDate.of(2026, 11, 28)).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
        jdbc.update("insert into article_tag(article_id, tagged_member_id) values (?, ?)", a.getId(), tagged);
        return a.getId();
    }

    @RepeatedTest(3)
    void friendsTaggingEachOtherAtOnceDoNotDeadlock() throws Exception {
        var a = member("서로태그A");
        var b = member("서로태그B");
        meal.markAte(a.getId()); // 두 사람 다 상태 행이 있는 경우(가장 흔함)
        meal.markAte(b.getId());
        var when = LocalDateTime.of(2026, 11, 28, 12, 0);
        var errs = Collections.synchronizedList(new ArrayList<Throwable>());
        for (int round = 0; round < 15; round++) {
            var e1 = new ArticleCreatedEvent(article(a, b.getId()), a.getId(), null, when);
            var e2 = new ArticleCreatedEvent(article(b, a.getId()), b.getId(), null, when);
            var start = new CyclicBarrier(2);
            var pool = Executors.newFixedThreadPool(2);
            List<java.util.concurrent.Future<?>> fs = List.of(
                    pool.submit(() -> { try { start.await(); listener.handle(e1); } catch (Throwable t) { errs.add(t); } }),
                    pool.submit(() -> { try { start.await(); listener.handle(e2); } catch (Throwable t) { errs.add(t); } }));
            for (var f : fs) f.get(60, TimeUnit.SECONDS);
            pool.shutdownNow();
        }
        assertTrue(errs.isEmpty(), errs.size() + "건 실패: " + (errs.isEmpty() ? "" : errs.get(0)));
    }

    /** 리뷰 R8-1: 상관없는 두 글, 글쓴이는 행이 있고 태그된 친구는 행이 없음. 있는 행에 insert 를 부르면 기본 키 끝 갭 잠금으로 교착이 났다. */
    @RepeatedTest(3)
    void unrelatedPostsWithNewTaggedFriendsDoNotDeadlock() throws Exception {
        var when = LocalDateTime.of(2026, 11, 28, 12, 0);
        var errs = Collections.synchronizedList(new ArrayList<Throwable>());
        for (int round = 0; round < 30; round++) {
            var a = member("글쓴이A"); var b = member("글쓴이B");
            meal.markAte(a.getId());
            meal.markAte(b.getId());
            var fa = member("새친구A"); var fb = member("새친구B");
            var e1 = new ArticleCreatedEvent(article(a, fa.getId()), a.getId(), null, when);
            var e2 = new ArticleCreatedEvent(article(b, fb.getId()), b.getId(), null, when);
            var start = new CyclicBarrier(2);
            var pool = Executors.newFixedThreadPool(2);
            List<java.util.concurrent.Future<?>> fs = List.of(
                    pool.submit(() -> { try { start.await(); listener.handle(e1); } catch (Throwable t) { errs.add(t); } }),
                    pool.submit(() -> { try { start.await(); listener.handle(e2); } catch (Throwable t) { errs.add(t); } }));
            for (var f : fs) f.get(60, TimeUnit.SECONDS);
            pool.shutdownNow();
        }
        assertTrue(errs.isEmpty(), errs.size() + "건 실패: " + (errs.isEmpty() ? "" : errs.get(0)));
    }
}
