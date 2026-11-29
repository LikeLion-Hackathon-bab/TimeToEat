package com.example.timetoeat.qa.tx;

import com.example.timetoeat.domain.article.dto.request.CreateCommentRequest;
import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.*;

/** 대역 없이 실제 MySQL 에서 진짜로 동시에 부른다. H2 는 외래 키 공유 잠금 교착과 반복 읽기 스냅샷을 재현하지 못한다. */
class TxRealMySqlConcurrencyIT extends QaIntegrationSupport {
    @Autowired ArticleCommandService cmd;
    @Autowired ArticleRepository articles;
    @Autowired JwtService jwt;
    @Autowired MealStatusService meal;

    private Article article(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://img.example/a.jpg")
                .mealDate(LocalDate.of(2026, 11, 28)).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
    }

    private List<Throwable> race(int n, IntFunction<Object> work) throws Exception {
        var start = new CyclicBarrier(n);
        var pool = Executors.newFixedThreadPool(n);
        var errs = Collections.synchronizedList(new ArrayList<Throwable>());
        var fs = new ArrayList<Future<?>>();
        for (int i = 0; i < n; i++) { int k = i; fs.add(pool.submit(() -> { try { start.await(); work.apply(k); } catch (Throwable t) { errs.add(t); } })); }
        for (var f : fs) f.get(60, TimeUnit.SECONDS);
        pool.shutdownNow();
        return errs;
    }

    private static String summary(List<Throwable> errs) {
        var m = new TreeMap<String, Integer>();
        for (var t : errs) m.merge(t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage()).replaceAll("\\s+", " ").substring(0, Math.min(120, String.valueOf(t.getMessage()).length())), 1, Integer::sum);
        return m.toString();
    }

    @Test void manyMembersLikeSameArticle() throws Exception {
        var author = member("작성자");
        var a = article(author);
        int n = 8;
        var fans = new ArrayList<MemberEntity>();
        for (int i = 0; i < n; i++) { fans.add(member("팬" + i)); befriend(author, fans.get(i)); }
        var errs = race(n, k -> cmd.toggleLike(a.getId(), fans.get(k).getId()));
        int count = jdbc.queryForObject("select like_count from article where id=?", Integer.class, a.getId());
        int rows = jdbc.queryForObject("select count(*) from article_like where article_id=?", Integer.class, a.getId());
        System.out.println("REVIEW likes: errors=" + errs.size() + " " + summary(errs) + " like_count=" + count + " rows=" + rows);
        assertTrue(errs.isEmpty(), summary(errs));
        assertEquals(n, count); assertEquals(n, rows);
    }

    @Test void sameMemberDoubleTap() throws Exception {
        var author = member("작성자2");
        var a = article(author);
        var fan = member("더블탭");
        befriend(author, fan);
        var errs = race(2, k -> cmd.toggleLike(a.getId(), fan.getId()));
        int count = jdbc.queryForObject("select like_count from article where id=?", Integer.class, a.getId());
        int rows = jdbc.queryForObject("select count(*) from article_like where article_id=?", Integer.class, a.getId());
        System.out.println("REVIEW doubletap: errors=" + errs.size() + " " + summary(errs) + " like_count=" + count + " rows=" + rows);
        assertTrue(errs.isEmpty(), summary(errs));
        assertEquals(rows, count);
    }

    @Test void manyMembersCommentSameArticle() throws Exception {
        var author = member("작성자3");
        var a = article(author);
        int n = 8;
        var people = new ArrayList<MemberEntity>();
        for (int i = 0; i < n; i++) { people.add(member("댓글" + i)); befriend(author, people.get(i)); }
        var errs = race(n, k -> cmd.addComment(a.getId(), people.get(k).getId(), CreateCommentRequest.builder().content("c" + k).build()));
        int count = jdbc.queryForObject("select comment_count from article where id=?", Integer.class, a.getId());
        int rows = jdbc.queryForObject("select count(*) from article_comment where article_id=?", Integer.class, a.getId());
        System.out.println("REVIEW comments: errors=" + errs.size() + " " + summary(errs) + " comment_count=" + count + " rows=" + rows);
        assertTrue(errs.isEmpty(), summary(errs));
        assertEquals(n, count);
    }

    @Test void firstLoginRace() throws Exception {
        var m = member("첫로그인");
        var errs = race(4, k -> jwt.issueForMember(m.getId()));
        int rows = jdbc.queryForObject("select count(*) from refresh_token where member_id=?", Integer.class, m.getId());
        System.out.println("REVIEW login: errors=" + errs.size() + " " + summary(errs) + " rows=" + rows);
        assertTrue(errs.isEmpty(), summary(errs));
        assertEquals(4, rows, "기기마다 한 행");
    }

    /** #208 리뷰: refresh 행 없는 회원에 로그인 4건 동시. 회원 행 잠금 전에는 갭 잠금 교착으로 한 건이 실패했다. */
    @org.junit.jupiter.api.RepeatedTest(5) void firstLoginRaceNoDeadlock() throws Exception {
        var m = member("첫로그인반복");
        var errs = race(4, k -> jwt.issueForMember(m.getId()));
        assertTrue(errs.isEmpty(), summary(errs));
        assertEquals(4, jdbc.queryForObject("select count(*) from refresh_token where member_id=?", Integer.class, m.getId()));
    }

    /** 동시 로그인이 많아도 기기 상한(10)을 넘지 않는다. 앞 로그인이 넣은 행을 잠금 읽기로 보고 정리한다. */
    @Test void concurrentLoginsKeepSessionCap() throws Exception {
        var m = member("상한");
        for (int i = 0; i < 8; i++) jwt.issueForMember(m.getId());
        var errs = race(6, k -> jwt.issueForMember(m.getId()));
        assertTrue(errs.isEmpty(), summary(errs));
        assertEquals(10, jdbc.queryForObject("select count(*) from refresh_token where member_id=?", Integer.class, m.getId()));
    }

    @Test void mealStatusFirstCreateRace() throws Exception {
        var m = member("첫식사");
        var errs = race(4, k -> { meal.markAte(m.getId()); return null; });
        int rows = jdbc.queryForObject("select count(*) from member_meal_status where member_id=?", Integer.class, m.getId());
        System.out.println("REVIEW meal: errors=" + errs.size() + " " + summary(errs) + " rows=" + rows);
        assertTrue(errs.isEmpty(), summary(errs));
        assertEquals(1, rows);
    }
}
