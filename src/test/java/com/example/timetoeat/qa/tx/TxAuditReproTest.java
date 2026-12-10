package com.example.timetoeat.qa.tx;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleTag;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.repository.ArticleLikeRepository;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import com.example.timetoeat.domain.meal.listener.MealStatusOnArticleCreatedListener;
import com.example.timetoeat.domain.meal.repository.MemberMealStatusRepository;
import com.example.timetoeat.domain.meal.service.MealStatusService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import com.example.timetoeat.global.auth.jwt.JwtService;
import com.example.timetoeat.global.auth.jwt.RefreshRotationGrace;
import com.example.timetoeat.global.auth.service.MemberService;
import com.example.timetoeat.global.config.TimeConfig;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 데이터 정합성 점검(TX-AUDIT) 재현 시험. 실제 Spring 트랜잭션 + H2(MySQL 모드)로 돈다.
 * 각 시험은 "기대하는 올바른 동작"을 단언한다. 지금 코드에서 실패하면 결함이 재현된 것이다.
 * 경합 창은 저장소 대역(조회 결과만 바꾸고 쓰기는 진짜 저장소로 보냄)으로 고정해 매번 같은 결과가 나오게 했다.
 */
@Tag("tx-audit-repro")
@DataJpaTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:txaudit;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.show-sql=false",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
})
@org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase(replace = org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = {
        "jwt.secret=tx-audit-secret-0123456789-0123456789-0123456789",
        "jwt.access-token-expiration=3600000",
        "jwt.refresh-token-expiration=604800000",
})
@Import({TimeConfig.class, TxAuditReproTest.Hooks.class,
        ArticleCommandService.class, MealStatusService.class, com.example.timetoeat.domain.meal.service.MealStatusRowCreator.class, com.example.timetoeat.domain.meal.service.ShortLockWait.class, MealStatusOnArticleCreatedListener.class,
        JwtService.class, JwtProvider.class, RefreshRotationGrace.class, MemberService.class,
        com.example.timetoeat.domain.friend.service.FriendDirectory.class,
        com.example.timetoeat.domain.block.service.BlockQueryService.class,
        com.example.timetoeat.domain.article.service.ArticleAccess.class})
@Transactional(propagation = Propagation.NOT_SUPPORTED) // 서비스가 스스로 커밋하게 한다
class TxAuditReproTest {

    /** 경합 창을 흉내 내는 스위치. 조회만 가로채고 쓰기는 진짜 저장소로 간다. */
    static final AtomicBoolean HIDE_EXISTING_LIKE = new AtomicBoolean();
    static final AtomicBoolean HIDE_EXISTING_REFRESH = new AtomicBoolean();
    static final AtomicBoolean HIDE_EXISTING_MEAL_STATUS = new AtomicBoolean();
    static volatile CyclicBarrier ARTICLE_READ_BARRIER;

    @TestConfiguration
    static class Hooks {
        /** 글쓰기 횟수 제한은 이 시험의 대상이 아니다. 아무것도 막지 않는 대역. */
        @Bean
        com.example.timetoeat.global.ratelimit.ActionLimiter actionLimiter() {
            return org.mockito.Mockito.mock(com.example.timetoeat.global.ratelimit.ActionLimiter.class);
        }

        @Bean
        com.example.timetoeat.global.image.ImageUrlPolicy imageUrlPolicy() {
            return new com.example.timetoeat.global.image.ImageUrlPolicy("");
        }

        @Bean @Primary
        ArticleLikeRepository likeHook(@Qualifier("articleLikeRepository") ArticleLikeRepository real) {
            return wrap(ArticleLikeRepository.class, real, (m, a) ->
                    HIDE_EXISTING_LIKE.get() && m.equals("findByArticle_IdAndMember_Id") ? Optional.empty() : null);
        }

        @Bean @Primary
        ArticleRepository articleHook(@Qualifier("articleRepository") ArticleRepository real) {
            return wrap(ArticleRepository.class, real, null, (m, result) -> {
                CyclicBarrier b = ARTICLE_READ_BARRIER;
                if (b != null && m.equals("findById")) {
                    try { b.await(5, TimeUnit.SECONDS); } catch (Exception e) { throw new IllegalStateException(e); }
                }
            });
        }

        @Bean @Primary
        RefreshTokenRepository refreshHook(@Qualifier("refreshTokenRepository") RefreshTokenRepository real) {
            return wrap(RefreshTokenRepository.class, real, (m, a) ->
                    m.equals("findByMemberIdForUpdate") && HIDE_EXISTING_REFRESH.getAndSet(false) ? Optional.empty() : null);
        }

        @Bean @Primary
        MemberMealStatusRepository mealHook(@Qualifier("memberMealStatusRepository") MemberMealStatusRepository real) {
            return wrap(MemberMealStatusRepository.class, real, (m, a) ->
                    m.equals("findByMember_Id") && HIDE_EXISTING_MEAL_STATUS.getAndSet(false) ? Optional.empty()
                    : m.equals("existsByMember_Id") && HIDE_EXISTING_MEAL_STATUS.getAndSet(false) ? Boolean.FALSE : null);
        }
    }

    interface Before { Object apply(String method, Object[] args); }
    interface After { void accept(String method, Object result); }

    static <T> T wrap(Class<T> type, T real, Before before) { return wrap(type, real, before, null); }

    @SuppressWarnings("unchecked")
    static <T> T wrap(Class<T> type, T real, Before before, After after) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            if (before != null) {
                Object r = before.apply(m.getName(), a);
                if (r != null) return r;
            }
            try {
                Object result = m.invoke(real, a);
                if (after != null) after.accept(m.getName(), result);
                return result;
            } catch (InvocationTargetException e) {
                throw e.getTargetException();
            }
        });
    }

    @Autowired MemberJpaRepository members;
    @Autowired ArticleRepository articles;
    @Autowired ArticleTagRepository tags;
    @Autowired ArticleLikeRepository likes;
    @Autowired RefreshTokenRepository refreshTokens;
    @Autowired MemberMealStatusRepository mealStatuses;
    @Autowired ArticleCommandService articleCommands;
    @Autowired MealStatusOnArticleCreatedListener mealListener;
    @Autowired JwtService jwt;
    @Autowired PlatformTransactionManager txManager;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private static final AtomicInteger SEQ = new AtomicInteger();

    @AfterEach
    void reset() {
        HIDE_EXISTING_LIKE.set(false);
        HIDE_EXISTING_REFRESH.set(false);
        HIDE_EXISTING_MEAL_STATUS.set(false);
        ARTICLE_READ_BARRIER = null;
    }

    private <T> T tx(java.util.function.Supplier<T> work) {
        return new TransactionTemplate(txManager).execute(s -> work.get());
    }

    private MemberEntity member(String email) {
        return tx(() -> members.save(MemberEntity.builder()
                .username("회원" + SEQ.incrementAndGet()).email(email).role(Role.ROLE_MEMBER).build()));
    }

    private MemberEntity member() { return member("tx" + SEQ.incrementAndGet() + "@example.com"); }

    /** 친구 맺기: a의 추천 코드를 b가 수령한 행. 좋아요는 글쓴이의 친구만 누를 수 있다. */
    private void befriend(MemberEntity a, MemberEntity b) {
        LocalDateTime now = LocalDateTime.now();
        tx(() -> jdbc.update("insert into referral_code (inviter_id, code, expires_at, used_by_id, used_at, created_at, updated_at) "
                        + "values (?, ?, ?, ?, ?, ?, ?)",
                a.getId(), "TX" + SEQ.incrementAndGet(), now.plusDays(7), b.getId(), now, now, now));
    }

    private Article article(MemberEntity author) {
        return tx(() -> articles.save(Article.builder()
                .author(members.getReferenceById(author.getId()))
                .imageUrl("https://img.example/" + SEQ.incrementAndGet() + ".jpg")
                .mealDate(LocalDate.of(2026, 11, 28)).mealTime(LocalTime.NOON)
                .method(UploadMethod.CAMERA).build()));
    }

    /**
     * TX-1 시연 회원 refresh 거절 시 토큰 삭제가 롤백된다.
     * JwtService.reissue 는 deleteAllByMemberId 뒤 CustomException 을 던진다. @Transactional 은 RuntimeException 에 롤백하므로
     * 삭제가 커밋되지 않는다. 기존 DemoMemberReissueTest 는 mock 으로 "삭제 호출"만 확인해서 이 문제를 못 잡는다.
     */
    @Test
    void tx1_demoRefreshRejectedShouldDeleteStoredToken() {
        MemberEntity demo = member("qa_demo1@users.noreply.babmuckdang");
        String refresh = jwt.issueForMember(demo.getId()).getRefreshToken();
        assertTrue(refreshTokens.existsByMemberId(demo.getId()));

        assertThrows(CustomException.class, () -> jwt.reissue(refresh)); // 시연 창 없음 = 닫힘

        assertFalse(refreshTokens.existsByMemberId(demo.getId()),
                "거절하면서 지운 refresh 토큰이 DB에 남아 있다(삭제가 같은 트랜잭션과 함께 롤백됨)");
    }

    /**
     * TX-2 좋아요 두 번 빠르게 누르기(같은 회원 동시 요청). 둘 다 "없음"을 본 뒤 하나가 유니크 충돌을 받는다.
     * toggleLike 는 DataIntegrityViolationException 을 잡고 정상 응답을 만들지만, 저장소 프록시가 이미 트랜잭션을
     * rollback-only 로 표시했으므로 커밋 때 UnexpectedRollbackException(500)이 난다.
     */
    @Test
    void tx2_duplicateLikeRaceShouldNotFail() {
        MemberEntity author = member();
        MemberEntity fan = member();
        befriend(author, fan);
        Article a = article(author);
        articleCommands.toggleLike(a.getId(), fan.getId()); // 먼저 들어온 요청이 커밋됨

        HIDE_EXISTING_LIKE.set(true); // 늦은 요청은 조회 시점에 아직 행을 못 봤다
        var res = assertDoesNotThrow(() -> articleCommands.toggleLike(a.getId(), fan.getId()),
                "유니크 충돌을 잡고도 커밋에서 UnexpectedRollbackException 이 난다");
        assertTrue(res.isLiked());
    }

    /**
     * TX-3 서로 다른 두 회원이 같은 글에 동시에 좋아요. Article 의 @Version 때문에 늦게 커밋한 쪽이
     * ObjectOptimisticLockingFailureException(500)을 받고 그 좋아요는 저장되지 않는다. 댓글(addComment)도 같다.
     */
    @Test
    void tx3_concurrentLikesFromTwoMembersShouldBothSucceed() throws Exception {
        MemberEntity author = member();
        MemberEntity u1 = member();
        MemberEntity u2 = member();
        befriend(author, u1);
        befriend(author, u2);
        Article a = article(author);

        ARTICLE_READ_BARRIER = new CyclicBarrier(2); // 둘 다 같은 version 을 읽은 뒤 진행
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> articleCommands.toggleLike(a.getId(), u1.getId()));
            Future<?> f2 = pool.submit(() -> articleCommands.toggleLike(a.getId(), u2.getId()));
            List<Throwable> errors = new ArrayList<>();
            for (Future<?> f : List.of(f1, f2)) {
                try { f.get(20, TimeUnit.SECONDS); } catch (ExecutionException e) { errors.add(e.getCause()); }
            }
            ARTICLE_READ_BARRIER = null;
            assertTrue(errors.isEmpty(), "동시 좋아요 중 실패: " + errors);
            assertEquals(2, tx(() -> articles.findById(a.getId()).orElseThrow().getLikeCount()));
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * TX-4 같은 회원의 첫 로그인 두 건이 겹칠 때(카카오 콜백 두 번, 시연 로그인 두 탭).
     * upsertRefreshToken 은 유니크 충돌을 잡고 update 로 넘어가지만 트랜잭션은 이미 rollback-only 라 로그인이 500 이 된다.
     */
    @Test
    void tx4_firstLoginRaceShouldFallBackToUpdate() {
        MemberEntity m = member();
        tx(() -> refreshTokens.save(RefreshToken.create(m.getId(), "other-tab-token", new Date(System.currentTimeMillis() + 60_000))));

        HIDE_EXISTING_REFRESH.set(true); // 이 요청은 잠금 조회 때 다른 탭의 행을 아직 못 봤다
        var token = assertDoesNotThrow(() -> jwt.issueForMember(m.getId()),
                "유니크 충돌 뒤 update 로 넘어가는 경로가 실패한다(rollback-only, 또는 실패한 엔티티가 남은 세션 flush)");
        // 기기마다 행을 두므로 다른 탭의 행과 이번 로그인 행이 함께 남는다(#206 같은 계정 여러 기기)
        assertTrue(refreshTokens.existsByToken(token.getRefreshToken()));
        assertTrue(refreshTokens.existsByToken("other-tab-token"));
    }

    /**
     * TX-5 글 작성 뒤 식사 상태 리스너(AFTER_COMMIT + REQUIRES_NEW)는 글쓴이와 태그된 사람을 한 트랜잭션에 묶는다.
     * 글쓴이 상태 행을 동시에 처음 만드는 경합(같은 회원 글 두 개 동시 업로드, 또는 ATE_NOW 와 겹침)에서 한 번 충돌하면
     * 태그된 친구들의 "먹음"까지 함께 롤백된다. 예외는 afterCompletion 에서 로그로만 삼켜져 응답은 200 이다.
     */
    @Test
    void tx5_mealStatusConflictForAuthorShouldNotDropTaggedFriends() {
        MemberEntity author = member();
        MemberEntity friend = member();
        Article a = article(author);
        tx(() -> {
            ArticleTag t = ArticleTag.of(members.getReferenceById(friend.getId()), articles.getReferenceById(a.getId()));
            t.accept(java.time.LocalDateTime.now()); // 수락된 태그만 식사 상태에 들어간다(#350)
            return tags.save(t);
        });
        // 다른 요청이 글쓴이 상태 행을 먼저 만들어 커밋했다
        new TransactionTemplate(txManager).executeWithoutResult(s ->
                mealStatuses.save(com.example.timetoeat.domain.meal.entity.MemberMealStatus.of(members.findById(author.getId()).orElseThrow())));

        HIDE_EXISTING_MEAL_STATUS.set(true); // 이 리스너는 글쓴이 행을 아직 못 봤다(있는지 확인 한 번만 속인다)
        try {
            mealListener.handle(new ArticleCreatedEvent(a.getId(), author.getId(), a.getImageUrl(), LocalDateTime.of(2026, 11, 28, 12, 0)));
        } catch (RuntimeException expectedInProdItIsSwallowed) {
            // 운영에서는 TransactionalApplicationListener 가 afterCompletion 에서 로그만 남기고 삼킨다
        }
        assertTrue(mealStatuses.findByMember_Id(friend.getId()).map(s -> s.getLastMealAt() != null).orElse(false),
                "글쓴이 행 충돌 하나로 태그된 친구의 식사 상태까지 저장되지 않았다");
    }
}
