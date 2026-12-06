package com.example.timetoeat.qa.tx;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.challenge.entity.ChallengeRewardHistory.RewardType;
import com.example.timetoeat.domain.challenge.repository.ChallengeRewardHistoryRepository;
import com.example.timetoeat.domain.challenge.service.ChallengeQueryService;
import com.example.timetoeat.domain.challenge.service.ChallengeRewardCommandService;
import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.qa.QaIntegrationSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 쿠폰 받기를 실제 MySQL(REPEATABLE READ)에서 진짜로 동시에 부른다. 시계는 요청마다 따로 고정한다. */
class ChallengeClaimConcurrencyIT extends QaIntegrationSupport {
    @Autowired ArticleRepository articles;
    @Autowired ChallengeRewardHistoryRepository rewards;
    @Autowired CouponCommandService coupons;
    @Autowired com.example.timetoeat.domain.reward.service.RewardStockService stock;
    @Autowired PlatformTransactionManager tm;
    static final ZoneId KST = ZoneId.of("Asia/Seoul");

    private Clock at(String kst) { return Clock.fixed(LocalDateTime.parse(kst).atZone(KST).toInstant(), KST); }

    private ChallengeRewardCommandService cmd(Clock c) {
        return new ChallengeRewardCommandService(new ChallengeQueryService(c, articles, rewards), rewards, members, coupons, stock, c);
    }

    private void posts(MemberEntity m, LocalDate from, LocalDate to) {
        for (var d = from; !d.isAfter(to); d = d.plusDays(1)) {
            Article a = articles.save(Article.builder().author(m).imageUrl("https://img.example/c.jpg")
                    .mealDate(d).mealTime(LocalTime.NOON).method(UploadMethod.CAMERA).build());
            jdbc.update("update article set created_at=? where id=?", d.atTime(12, 0), a.getId());
            mealLogged(a.getId(), m.getId());
        }
    }

    private String claim(Clock c, MemberEntity m) {
        try {
            new TransactionTemplate(tm).executeWithoutResult(s -> cmd(c).claim(m.getId(), RewardType.WEEK));
            return "204";
        } catch (CustomException e) {
            return String.valueOf(e.getBaseError().getHttpStatus().value());
        }
    }

    private int couponCount(MemberEntity m) {
        return jdbc.queryForObject("select count(*) from member_coupon where member_id=?", Integer.class, m.getId());
    }

    /** 두 요청을 같은 순간에 출발시킨다. 결과는 "204" 1개와 "409" 1개여야 한다. */
    private void race(MemberEntity m, Clock first, Clock second) throws Exception {
        var start = new CyclicBarrier(2);
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(() -> { start.await(); return claim(first, m); });
            var b = pool.submit(() -> { start.await(); return claim(second, m); });
            var got = new TreeMap<String, Integer>();
            got.merge(a.get(60, TimeUnit.SECONDS), 1, Integer::sum);
            got.merge(b.get(60, TimeUnit.SECONDS), 1, Integer::sum);
            assertEquals(Map.of("204", 1, "409", 1), got);
            assertEquals(1, couponCount(m));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void claimsAcrossMidnightGiveOneCoupon() throws Exception {
        // 23:59:59.9 와 00:00:00.1: achieved_at 이 12-07, 12-08 로 달라 유일 제약이 막지 못하는 경우
        for (int i = 0; i < 10; i++) {
            var m = member("자정" + i);
            posts(m, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 8));
            race(m, at("2026-12-07T23:59:59.900"), at("2026-12-08T00:00:00.100"));
        }
    }

    @Test void claimsAtSameInstantGiveOneCoupon() throws Exception {
        for (int i = 0; i < 10; i++) {
            var m = member("동시" + i);
            posts(m, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 7));
            var c = at("2026-12-07T13:00:00");
            race(m, c, c);
        }
    }
}
