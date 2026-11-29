package com.example.timetoeat.qa.tx;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.meal.listener.MealStatusOnArticleCreatedListener;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 글 작성 뒤 식사 상태 리스너는 요청 스레드에서 돈다. 다른 요청이 행을 오래 잡고 있어도
 * 기본 잠금 대기(50초)를 세 번 기다리지 않고 짧게 끝나야 하고, 연결의 대기 설정은 되돌려야 한다.
 */
class MealStatusLockWaitIT extends QaIntegrationSupport {
    @Autowired MealStatusOnArticleCreatedListener listener;
    @Autowired MealStatusService meal;
    @Autowired ArticleRepository articles;
    @Autowired PlatformTransactionManager txManager;

    private static final LocalDateTime WHEN = LocalDateTime.of(2026, 11, 28, 12, 0);

    @Test
    void lockWaitTimeoutIsShortAndUnlockedMembersAreSaved() throws Exception {
        var a = member("글쓴이");
        var b = member("잡힌친구");
        meal.markAte(a.getId());
        meal.markAte(b.getId());
        jdbc.update("update member_meal_status set last_meal_at = null where member_id in (?, ?)", a.getId(), b.getId());
        Article art = articles.save(Article.builder().author(a).imageUrl("https://img.example/w.jpg")
                .mealDate(LocalDate.of(2026, 11, 28)).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
        jdbc.update("insert into article_tag(article_id, tagged_member_id) values (?, ?)", art.getId(), b.getId());

        // 다른 요청이 B의 행을 12초 동안 잡고 있다(한 번에 처리 5초 + B 따로 5초보다 길게)
        var locked = new CountDownLatch(1);
        var pool = Executors.newSingleThreadExecutor();
        var holder = pool.submit(() -> new TransactionTemplate(txManager).executeWithoutResult(s -> {
            jdbc.queryForList("select id from member_meal_status where member_id = ? for update", b.getId());
            locked.countDown();
            try { Thread.sleep(12_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        assertTrue(locked.await(10, TimeUnit.SECONDS));

        long t0 = System.nanoTime();
        assertThrows(PessimisticLockingFailureException.class,
                () -> listener.handle(new ArticleCreatedEvent(art.getId(), a.getId(), null, WHEN)));
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        holder.get(30, TimeUnit.SECONDS);
        pool.shutdownNow();

        // 한 번에 처리(5초) 실패 → 회원마다 다시(잡힌 B만 5초 더). 50초씩 세 번 기다리지 않는다.
        assertTrue(ms >= 9_000 && ms < 14_000, "짧게 기다리고 회원마다 한 번씩만 다시 해야 한다: " + ms + "ms");
        // 잡히지 않은 글쓴이는 저장되고, 잡혀 있던 친구만 그대로다
        assertNotNull(jdbc.queryForObject("select last_meal_at from member_meal_status where member_id=?", LocalDateTime.class, a.getId()));
        assertNull(jdbc.queryForObject("select last_meal_at from member_meal_status where member_id=?", LocalDateTime.class, b.getId()));
    }

    @Test
    void lockWaitSettingIsRestoredOnTheConnection() {
        var m = member("설정복구");
        meal.markAte(m.getId());
        Integer before = jdbc.queryForObject("select @@global.innodb_lock_wait_timeout", Integer.class);
        Integer after = new TransactionTemplate(txManager).execute(s -> {
            meal.markAteAll(new TreeSet<>(java.util.List.of(m.getId())), WHEN);
            return jdbc.queryForObject("select @@session.innodb_lock_wait_timeout", Integer.class); // 같은 트랜잭션 = 같은 연결
        });
        assertEquals(before, after);
    }

    @Autowired com.example.timetoeat.domain.meal.service.ShortLockWait shortLockWait;

    /** 트랜잭션 밖에서는 set 과 되돌리기가 다른 연결로 갈 수 있어 쓰지 못하게 막는다. */
    @Test
    void shortLockWaitRefusesOutsideTransaction() {
        assertThrows(IllegalStateException.class, () -> shortLockWait.run(5, () -> 1));
        Integer inTx = new TransactionTemplate(txManager).execute(s -> shortLockWait.run(5, () -> 1));
        assertEquals(Integer.valueOf(1), inTx);
    }

    @Autowired com.example.timetoeat.domain.meal.service.MealStatusRowCreator rowCreator;

    /** 새 회원의 첫 행 만들기가 다른 요청의 커밋 안 된 insert 와 겹쳐도 기본 50초가 아니라 짧게 기다린다. */
    @Test
    void rowCreationWaitsShortly() throws Exception {
        var m = member("첫행겹침");
        var locked = new CountDownLatch(1);
        var pool = Executors.newSingleThreadExecutor();
        var holder = pool.submit(() -> new TransactionTemplate(txManager).executeWithoutResult(s -> {
            jdbc.update("insert into member_meal_status (member_id, created_at, updated_at) values (?, now(), now())", m.getId());
            locked.countDown();
            try { Thread.sleep(12_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }));
        assertTrue(locked.await(10, TimeUnit.SECONDS));

        long t0 = System.nanoTime();
        assertThrows(PessimisticLockingFailureException.class, () -> rowCreator.ensureRow(m.getId()));
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        holder.get(30, TimeUnit.SECONDS);
        pool.shutdownNow();

        assertTrue(ms >= 4_500 && ms < 9_000, "행 만들기는 짧게 기다려야 한다: " + ms + "ms");
        // 예외 뒤에도 풀 연결의 대기 설정은 원래 값이다
        Integer global = jdbc.queryForObject("select @@global.innodb_lock_wait_timeout", Integer.class);
        for (int i = 0; i < 5; i++) {
            assertEquals(global, jdbc.queryForObject("select @@session.innodb_lock_wait_timeout", Integer.class));
        }
    }
}
