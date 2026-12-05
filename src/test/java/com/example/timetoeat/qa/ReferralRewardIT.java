package com.example.timetoeat.qa;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.article.event.MealVerifiedEvent;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.referral.service.ReferralCommandService;
import com.example.timetoeat.domain.referral.service.ReferralQueryService;
import com.example.timetoeat.domain.referral.service.ReferralRewardListener;
import com.example.timetoeat.domain.referral.service.ReferralRewardService;
import com.example.timetoeat.domain.referral.service.ReferralRewardSweeper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 추천 보상(#354)을 실제 MySQL 에서 확인한다.
 * 등록 = PENDING(쿠폰 없음) → 가입한 사람의 첫 글 커밋 뒤 REWARDED(두 사람 한 장씩), 재고·상한·기한, 동시 처리 1회.
 */
class ReferralRewardIT extends QaIntegrationSupport {
    @Autowired ReferralCommandService referrals;
    @Autowired ReferralQueryService query;
    @Autowired ReferralRewardService rewards;
    @Autowired ReferralRewardListener listener;
    @Autowired ReferralRewardSweeper sweeper;
    @Autowired ArticleRepository articles;

    @AfterEach
    void cleanup() {
        jdbc.update("delete from reward_stock");
        ReflectionTestUtils.setField(rewards, "inviterRewardLimit", 20);
    }

    private int inviteCoupons(MemberEntity m) {
        return jdbc.queryForObject("select count(*) from member_coupon where member_id=? and title='친구 초대 리워드'",
                Integer.class, m.getId());
    }

    private String status(MemberEntity invitee) {
        return jdbc.queryForObject("select reward_status from referral_code where used_by_id=?", String.class, invitee.getId());
    }

    private long referralId(MemberEntity invitee) {
        return jdbc.queryForObject("select id from referral_code where used_by_id=?", Long.class, invitee.getId());
    }

    private MemberEntity[] joined(String tag) {
        var inviter = member("초대" + tag);
        var invitee = member("가입" + tag);
        referrals.redeem(invitee.getId(), referrals.create(inviter.getId()).getCode());
        return new MemberEntity[]{inviter, invitee};
    }

    /** 식사로 확인된 첫 식사 인증 글을 저장하고, 글 작성 커밋 뒤와 같은 이벤트를 넘긴다 */
    private void post(MemberEntity author) {
        var a = photoOnly(author);
        mealLogged(a.getId(), author.getId());
        listener.on(new ArticleCreatedEvent(a.getId(), author.getId(), a.getImageUrl(), LocalDateTime.now()));
    }

    /** 사진만 올린 글(음식이 안 보이고 메뉴도 고르지 않음) */
    private Article photoOnly(MemberEntity author) {
        return articles.save(Article.builder().author(author).imageUrl("https://cdn.example.invalid/r.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
    }

    @Test
    void photoWithoutMealIsNotRewardedUntilMealIsConfirmed() {
        var m = joined("사진");
        var a = photoOnly(m[1]);
        listener.on(new ArticleCreatedEvent(a.getId(), m[1].getId(), a.getImageUrl(), LocalDateTime.now()));
        sweeper.sweep();
        assertEquals("PENDING", status(m[1]), "음식이 확인되지 않은 사진은 보상하지 않는다");
        assertEquals(0, inviteCoupons(m[0]) + inviteCoupons(m[1]));

        // 메뉴를 고르면(식사 기록이 생기면) 그때 보상한다
        mealLogged(a.getId(), m[1].getId());
        listener.on(new MealVerifiedEvent(a.getId(), m[1].getId()));
        assertEquals("REWARDED", status(m[1]));
        assertEquals(1, inviteCoupons(m[0]));
        assertEquals(1, inviteCoupons(m[1]));
    }

    @Test
    void hiddenPostDoesNotQualify() {
        var m = joined("숨김");
        var a = photoOnly(m[1]);
        mealLogged(a.getId(), m[1].getId());
        jdbc.update("update article set hidden_at=now() where id=?", a.getId());
        listener.on(new MealVerifiedEvent(a.getId(), m[1].getId()));
        sweeper.sweep();
        assertEquals("PENDING", status(m[1]), "운영자가 숨긴 글은 식사 인증으로 치지 않는다");
        assertEquals(0, inviteCoupons(m[0]) + inviteCoupons(m[1]));
    }

    @Test
    void registrationIsPendingAndFirstPostRewardsBothOnce() {
        var m = joined("1");
        assertEquals("PENDING", status(m[1]));
        assertEquals(0, inviteCoupons(m[0]));
        assertEquals(0, inviteCoupons(m[1]), "가입만으로는 쿠폰 없음");
        assertEquals("PENDING", query.getMyStatus(m[0].getId()).getInvitees().get(0).getStatus().name());

        post(m[1]);
        assertEquals("REWARDED", status(m[1]));
        assertEquals(1, inviteCoupons(m[0]));
        assertEquals(1, inviteCoupons(m[1]));
        var s = query.getMyStatus(m[0].getId());
        assertEquals(1, s.getInviterRewardedCount());
        assertTrue(s.getInvitees().get(0).isInviterRewarded());
        assertEquals("REWARDED", query.getMyStatus(m[1].getId()).getInvited().getStatus().name());

        // 두 번째 글, 주기 점검, 같은 이벤트 재전송: 더 주지 않는다
        post(m[1]);
        sweeper.sweep();
        rewards.process(referralId(m[1]));
        assertEquals(1, inviteCoupons(m[0]));
        assertEquals(1, inviteCoupons(m[1]));
        // 받은 뒤 글을 지워도 회수하지 않는다
        jdbc.update("delete from article where author_id=?", m[1].getId());
        sweeper.sweep();
        assertEquals("REWARDED", status(m[1]));
        assertEquals(1, inviteCoupons(m[1]));
    }

    @Test
    void inviterPostDoesNotQualifyTheInvitee() {
        var m = joined("2");
        post(m[0]);
        sweeper.sweep();
        assertEquals("PENDING", status(m[1]));
        assertEquals(0, inviteCoupons(m[0]) + inviteCoupons(m[1]));
    }

    @Test
    void concurrentProcessingRewardsOnce() throws Exception {
        var m = joined("3");
        var a = articles.save(Article.builder().author(m[1]).imageUrl("https://cdn.example.invalid/c.jpg")
                .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
        mealLogged(a.getId(), m[1].getId());
        long id = referralId(m[1]);
        var pool = Executors.newFixedThreadPool(8);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<?>>();
        for (int i = 0; i < 8; i++) futures.add(pool.submit(() -> { start.await(); rewards.process(id); return null; }));
        start.countDown();
        for (var f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals("REWARDED", status(m[1]));
        assertEquals(1, inviteCoupons(m[0]));
        assertEquals(1, inviteCoupons(m[1]));
        assertEquals(2, jdbc.queryForObject("select count(*) from member_coupon where source_key like ?", Integer.class,
                "REFERRAL:" + id + ":%"));
    }

    @Test
    void outOfStockWaitsAsQualifiedThenRewardsAfterRefill() {
        jdbc.update("insert into reward_stock(reward_key, total_quantity, issued_count) values ('REFERRAL', 0, 0)");
        var m = joined("4");
        post(m[1]);
        assertEquals("QUALIFIED", status(m[1]), "첫 인증은 했지만 재고 없음");
        assertEquals(0, inviteCoupons(m[0]) + inviteCoupons(m[1]));

        jdbc.update("update reward_stock set total_quantity = 1 where reward_key='REFERRAL'");
        // 정리 작업이 하는 일과 같다. 다른 시험이 남긴 건이 재고를 먼저 쓰지 않게 이 건만 처리한다
        rewards.process(referralId(m[1]));
        assertEquals("REWARDED", status(m[1]));
        assertEquals(1, inviteCoupons(m[1]));
        assertEquals(1, jdbc.queryForObject("select issued_count from reward_stock where reward_key='REFERRAL'", Integer.class));

        // 재고를 다 쓴 뒤 다음 추천은 다시 기다린다
        var n = joined("4b");
        post(n[1]);
        assertEquals("QUALIFIED", status(n[1]));
        assertEquals(1, jdbc.queryForObject("select issued_count from reward_stock where reward_key='REFERRAL'", Integer.class));
    }

    @Test
    void inviterOverLimitStillRewardsInvitee() {
        ReflectionTestUtils.setField(rewards, "inviterRewardLimit", 1);
        var inviter = member("상한초대");
        var a = member("상한가입1");
        var b = member("상한가입2");
        referrals.redeem(a.getId(), referrals.create(inviter.getId()).getCode());
        referrals.redeem(b.getId(), referrals.create(inviter.getId()).getCode());
        post(a);
        post(b);
        assertEquals("REWARDED", status(a));
        assertEquals("REWARDED", status(b));
        assertEquals(1, inviteCoupons(inviter), "상한 1장");
        assertEquals(1, inviteCoupons(a));
        assertEquals(1, inviteCoupons(b), "가입한 사람은 그대로 받음");
        var s = query.getMyStatus(inviter.getId());
        assertEquals(1, s.getInviterRewardedCount());
        assertEquals(1, s.getInviterRewardLimit());
    }

    @Test
    void noFirstPostWithinWindowExpires() {
        var m = joined("5");
        jdbc.update("update referral_code set used_at = ? where used_by_id=?", LocalDateTime.now().minusDays(31), m[1].getId());
        sweeper.sweep();
        assertEquals("EXPIRED", status(m[1]));
        post(m[1]);
        sweeper.sweep();
        assertEquals("EXPIRED", status(m[1]));
        assertEquals(0, inviteCoupons(m[0]) + inviteCoupons(m[1]));
    }

    @Test
    void withdrawnInviteeIsNotRewardedAndWithdrawnInviterGetsNothing() {
        var m = joined("6");
        jdbc.update("update member set status='WITHDRAWN' where id=?", m[1].getId());
        post(m[1]);
        assertEquals("EXPIRED", status(m[1]));
        assertEquals(0, inviteCoupons(m[0]) + inviteCoupons(m[1]));

        var n = joined("7");
        jdbc.update("update member set status='WITHDRAWN' where id=?", n[0].getId());
        post(n[1]);
        assertEquals("REWARDED", status(n[1]));
        assertEquals(1, inviteCoupons(n[1]), "가입한 사람은 받음");
        assertEquals(0, inviteCoupons(n[0]), "탈퇴한 초대한 사람은 없음");
    }

    // 같은 카카오 계정으로 탈퇴·재가입하면 친구는 맺어도 보상은 한 번만(#354). 회원 번호는 HMAC 값으로만 남는다
    @Test
    void sameKakaoAccountIsRewardedOnlyOnceEvenAfterRejoining() {
        String kakaoId = "K-ref-" + System.nanoTime();
        var inviter = member("초대재가입");
        var first = member("처음가입");
        jdbc.update("insert into social_account (member_id, registration_id, provider_id, role) values (?, 'kakao', ?, 0)", first.getId(), kakaoId);
        referrals.redeem(first.getId(), referrals.create(inviter.getId()).getCode());
        // 탈퇴하면 social_account 는 지워지고, 같은 카카오로 새 회원이 생긴다
        jdbc.update("delete from social_account where member_id=?", first.getId());
        var again = member("다시가입");
        jdbc.update("insert into social_account (member_id, registration_id, provider_id, role) values (?, 'kakao', ?, 0)", again.getId(), kakaoId);
        var code = referrals.create(inviter.getId()).getCode();
        // 친구는 맺지만 보상 대상이 아니다. 첫 인증을 해도 쿠폰이 없다
        referrals.redeem(again.getId(), code);
        assertEquals("INELIGIBLE", status(again));
        post(again);
        assertEquals("INELIGIBLE", status(again));
        assertEquals(0, inviteCoupons(again));
        assertTrue(jdbc.queryForObject("select count(*) from referral_identity", Integer.class) > 0);
        assertEquals(0, jdbc.queryForObject("select count(*) from referral_identity where identity_hash like ?", Integer.class, "%" + kakaoId + "%"),
                "카카오 번호를 그대로 남기지 않는다");
        code = referrals.create(inviter.getId()).getCode();
        // 다른 카카오 계정은 된다
        var other = member("다른카카오");
        jdbc.update("insert into social_account (member_id, registration_id, provider_id, role) values (?, 'kakao', ?, 0)", other.getId(), kakaoId + "x");
        referrals.redeem(other.getId(), code);
        assertEquals("PENDING", status(other));
    }

    @Test
    void redeemingEachOthersCodesIsNotRewardedTheSecondTime() {
        var pair = joined("서로");
        referrals.redeem(pair[0].getId(), referrals.create(pair[1].getId()).getCode());
        assertEquals("PENDING", status(pair[1]));
        assertEquals("INELIGIBLE", status(pair[0]));
    }

    // 같은 초대한 사람의 친구 여럿이 동시에 첫 인증을 해도 초대한 사람 쿠폰은 한도를 넘지 않는다(리뷰 M1)
    @Test
    void inviterLimitHoldsWhenManyInviteesQualifyAtOnce() throws Exception {
        ReflectionTestUtils.setField(rewards, "inviterRewardLimit", 2);
        var inviter = member("동시초대");
        int n = 6;
        var ids = new ArrayList<Long>();
        var invitees = new ArrayList<MemberEntity>();
        for (int i = 0; i < n; i++) {
            var invitee = member("동시가입" + i);
            referrals.redeem(invitee.getId(), referrals.create(inviter.getId()).getCode());
            var a = articles.save(Article.builder().author(invitee).imageUrl("https://cdn.example.invalid/m" + i + ".jpg")
                    .mealDate(LocalDate.now()).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
            mealLogged(a.getId(), invitee.getId());
            ids.add(referralId(invitee));
            invitees.add(invitee);
        }
        var pool = Executors.newFixedThreadPool(n);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<?>>();
        for (Long id : ids) futures.add(pool.submit(() -> { start.await(); rewards.process(id); return null; }));
        start.countDown();
        for (var f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(2, inviteCoupons(inviter), "초대한 사람은 한도 2장까지");
        for (var invitee : invitees) assertEquals(1, inviteCoupons(invitee));
    }
}
