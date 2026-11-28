package com.example.timetoeat.qa.tx;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.meal.listener.MealStatusOnArticleCreatedListener;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 식사 상태 행이 아직 없는 새 회원이 낀 글이 동시에 올라와도 교착 없이 모두 "먹음"이 되어야 한다(#221).
 * 회원 id 순으로 잠가도, insert … on duplicate key update 가 표 끝에 거는 잠금과 다른 요청의 새 행 insert 가 엇갈렸다.
 */
class MealStatusNewRowRaceIT extends QaIntegrationSupport {
    @Autowired MealStatusOnArticleCreatedListener listener;
    @Autowired MealStatusService meal;
    @Autowired ArticleRepository articles;

    private static final LocalDateTime WHEN = LocalDateTime.of(2026, 11, 28, 12, 0);

    private ArticleCreatedEvent post(MemberEntity author, List<MemberEntity> tagged) {
        Article a = articles.save(Article.builder().author(author).imageUrl("https://img.example/n.jpg")
                .mealDate(LocalDate.of(2026, 11, 28)).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
        for (var t : tagged) jdbc.update("insert into article_tag(article_id, tagged_member_id) values (?, ?)", a.getId(), t.getId());
        return new ArticleCreatedEvent(a.getId(), author.getId(), null, WHEN);
    }

    /** 리뷰 재현: 기존 행 있는 회원 4, 새 회원 5·9. T1 = 5 글에 9 태그, T2 = 4 글에 5 태그. */
    @Test
    void reviewerCaseNewMembersPostingAtOnce() throws Exception {
        int failedRounds = 0;
        for (int round = 0; round < 10; round++) {
            var old = member("기존");
            meal.markAte(old.getId());
            var n1 = member("새회원1");
            var n2 = member("새회원2");
            var errs = race(List.of(post(n1, List.of(n2)), post(old, List.of(n1))));
            if (!errs.isEmpty()) failedRounds++;
            for (var m : List.of(old, n1, n2)) assertMealAt(m, errs);
        }
        assertEquals(0, failedRounds, "교착으로 실패한 라운드 수");
    }

    /** 무작위: 3명씩 묶인 글 3개가 동시에, 일부 회원만 기존 행이 있음. */
    @Test
    void randomNewAndExistingRows() throws Exception {
        var rnd = new Random(221);
        var errs = Collections.synchronizedList(new ArrayList<Throwable>());
        for (int round = 0; round < 30; round++) {
            List<MemberEntity> ms = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                var m = member("무작위");
                if (rnd.nextBoolean()) meal.markAte(m.getId());
                ms.add(m);
            }
            List<ArticleCreatedEvent> events = new ArrayList<>();
            for (int t = 0; t < 3; t++) {
                var pick = new ArrayList<>(ms);
                Collections.shuffle(pick, rnd);
                events.add(post(pick.get(0), pick.subList(1, 3)));
            }
            errs.addAll(race(events));
        }
        assertTrue(errs.isEmpty(), errs.size() + "건 실패: " + (errs.isEmpty() ? "" : errs.get(0)));
    }

    /** 리뷰 R8-2: 여러 글이 같은 새 회원을 동시에 처음 만든다. 존재 확인 때 없던 행을 다른 요청이 그사이 만들면 갭 잠금이 남았다. */
    @Test
    void manyPostsCreateSameNewMemberRowAtOnce() throws Exception {
        var errs = Collections.synchronizedList(new ArrayList<Throwable>());
        for (int round = 0; round < 20; round++) {
            var shared1 = member("공통새회원1");
            var shared2 = member("공통새회원2");
            List<ArticleCreatedEvent> events = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                var author = member("글쓴이");
                if (t % 2 == 0) meal.markAte(author.getId());
                var own = member("각자새회원");
                events.add(post(author, List.of(shared1, shared2, own)));
            }
            errs.addAll(race(events));
            assertMealAt(shared1, errs);
            assertMealAt(shared2, errs);
        }
        assertTrue(errs.isEmpty(), errs.size() + "건 실패: " + (errs.isEmpty() ? "" : errs.get(0)));
    }

    /** 리뷰 R8-2 모양: 8개 글이 동시에, 5명 중 2명만 행이 있음, 글마다 무작위 태그 2명. 라운드마다 새 회원. */
    @Test
    void eightPostsAtOnceWithFreshMembers() throws Exception {
        var rnd = new Random(8);
        var errs = Collections.synchronizedList(new ArrayList<Throwable>());
        for (int round = 0; round < 25; round++) {
            List<MemberEntity> ms = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                var m = member("여덟");
                if (i < 2) meal.markAte(m.getId());
                ms.add(m);
            }
            List<ArticleCreatedEvent> events = new ArrayList<>();
            for (int t = 0; t < 8; t++) {
                var pick = new ArrayList<>(ms);
                Collections.shuffle(pick, rnd);
                events.add(post(pick.get(0), pick.subList(1, 3)));
            }
            errs.addAll(race(events));
        }
        assertTrue(errs.isEmpty(), errs.size() + "건 실패: " + (errs.isEmpty() ? "" : errs.get(0)));
    }

    private void assertMealAt(MemberEntity m, List<Throwable> errs) {
        var at = jdbc.queryForList("select last_meal_at from member_meal_status where member_id=?", m.getId());
        assertEquals(1, at.size(), "member " + m.getId() + " 행, 오류: " + errs);
        assertTrue(at.get(0).get("last_meal_at") != null, "member " + m.getId() + " 먹음 처리 안 됨, 오류: " + errs);
    }

    private List<Throwable> race(List<ArticleCreatedEvent> events) throws Exception {
        var start = new CyclicBarrier(events.size());
        var pool = Executors.newFixedThreadPool(events.size());
        var errs = Collections.synchronizedList(new ArrayList<Throwable>());
        List<Future<?>> fs = new ArrayList<>();
        for (var e : events) fs.add(pool.submit(() -> { try { start.await(); listener.handle(e); } catch (Throwable t) { errs.add(t); } }));
        for (var f : fs) f.get(60, TimeUnit.SECONDS);
        pool.shutdownNow();
        return errs;
    }
}
