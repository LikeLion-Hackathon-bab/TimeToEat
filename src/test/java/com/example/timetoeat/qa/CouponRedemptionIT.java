package com.example.timetoeat.qa;

import com.example.timetoeat.domain.coupon.entity.RedemptionStatus;
import com.example.timetoeat.domain.coupon.exception.CouponErrorCode;
import com.example.timetoeat.domain.coupon.service.CouponCommandService;
import com.example.timetoeat.domain.coupon.service.CouponRedemptionService;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.merchant.service.MerchantRedemptionService;
import com.example.timetoeat.global.error.BaseError;
import com.example.timetoeat.global.error.exception.CustomException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.FileSystemResource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 쿠폰 사용 코드와 가맹점 직원 승인(#355)을 실제 MySQL 에서 확인한다.
 * 코드 받기 = PENDING(사용 전) → 직원 확인 → 승인(동시에 눌러도 한 번) = 쿠폰 사용. 옛 코드·만료·취소·다른 가맹점 거절.
 */
class CouponRedemptionIT extends QaIntegrationSupport {
    @Autowired CouponCommandService coupons;
    @Autowired CouponRedemptionService redemption;
    @Autowired com.example.timetoeat.domain.coupon.service.CouponCodeExpirer expirer;
    @Autowired MerchantRedemptionService merchant;
    @Autowired DataSource dataSource;
    @Autowired com.example.timetoeat.domain.member.service.WithdrawalDataEraser eraser;
    @Autowired org.springframework.transaction.PlatformTransactionManager tm;

    private static volatile boolean schemaReady;
    private long m1, m2;
    private MemberEntity staff1, staff1b, staff2, owner;

    @BeforeEach
    void setUp() {
        if (!schemaReady) {
            // Hibernate 가 만든 표에 식 열·유일 키를 더한다(운영 migrate.sh 처럼 이미 있는 것은 넘어간다)
            var p = new ResourceDatabasePopulator(new FileSystemResource("db/coupon_redemption.sql"));
            p.setContinueOnError(true);
            p.execute(dataSource);
            schemaReady = true;
        }
        m1 = merchantRow("가맹점1");
        m2 = merchantRow("가맹점2");
        staff1 = staff("직원1", m1);
        staff1b = staff("직원1b", m1);
        staff2 = staff("직원2", m2);
        owner = member("김민수");
    }

    private long merchantRow(String name) {
        jdbc.update("insert into merchant(name, created_at, updated_at) values (?, now(6), now(6))", name);
        return jdbc.queryForObject("select max(id) from merchant", Long.class);
    }

    private MemberEntity staff(String name, long merchantId) {
        var m = member(name);
        jdbc.update("insert into merchant_staff(merchant_id, member_id, created_at, updated_at) values (?, ?, now(6), now(6))",
                merchantId, m.getId());
        return m;
    }

    private long coupon() { return coupons.issueRewardCoupon(owner.getId(), "WEEK").getCouponId(); }

    private boolean used(long couponId) {
        return jdbc.queryForObject("select used_at is not null from member_coupon where id=?", Boolean.class, couponId);
    }

    private static BaseError err(Runnable r) {
        return assertThrows(CustomException.class, r::run).getBaseError();
    }

    @Test
    void codeThenStaffApprovalUsesCouponExactlyOnceEvenFromTwoDevices() throws Exception {
        long id = coupon();
        var started = redemption.start(owner.getId(), id);
        assertEquals(RedemptionStatus.PENDING, started.getStatus());
        assertTrue(started.getCode().matches("\\d{6}"));
        assertTrue(started.getRemainingSeconds() > 100 && started.getRemainingSeconds() <= 120);
        assertFalse(used(id), "코드만 받아서는 사용 전");

        var v = merchant.verify(staff1.getId(), " " + started.getCode() + " ");
        assertEquals("김*수", v.getMemberName());
        assertTrue(v.isUsable());
        assertFalse(used(id), "확인만으로는 사용 전");

        var ok = new AtomicInteger();
        var codes = new ConcurrentLinkedQueue<BaseError>();
        var pool = Executors.newFixedThreadPool(6);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<?>>();
        for (int i = 0; i < 6; i++) {
            var who = i % 2 == 0 ? staff1 : staff1b;
            futures.add(pool.submit(() -> {
                start.await();
                try { merchant.approve(who.getId(), v.getRedemptionId(), started.getCode(), false); ok.incrementAndGet(); }
                catch (CustomException e) { codes.add(e.getBaseError()); }
                return null;
            }));
        }
        start.countDown();
        for (var f : futures) f.get(60, TimeUnit.SECONDS);
        pool.shutdown();
        assertEquals(1, ok.get());
        assertTrue(codes.stream().allMatch(c -> c == CouponErrorCode.CODE_ALREADY_APPROVED), codes.toString());
        assertTrue(used(id));
        assertEquals(1, jdbc.queryForObject("select count(*) from coupon_redemption where coupon_id=? and status='APPROVED'",
                Integer.class, id));

        assertEquals(RedemptionStatus.APPROVED, redemption.current(owner.getId(), id).getStatus());
        assertNull(redemption.current(owner.getId(), id).getCode());
        var h = merchant.history(staff1.getId(), null);
        assertEquals(1, h.getCount());
        assertEquals("김*수", h.getItems().get(0).getMemberName());
        assertEquals(0, merchant.history(staff2.getId(), null).getCount(), "다른 가맹점 내역에는 없음");
        // 사용한 쿠폰은 새 코드를 받을 수 없다
        assertEquals(CouponErrorCode.COUPON_ALREADY_USED, err(() -> redemption.start(owner.getId(), id)));
    }

    @Test
    void reissueCancelsOldCodeAndCancelAndExpiryAreRejected() {
        long id = coupon();
        var first = redemption.start(owner.getId(), id);
        var second = redemption.start(owner.getId(), id);
        assertEquals(CouponErrorCode.CODE_NOT_FOUND, err(() -> merchant.verify(staff1.getId(), first.getCode())));
        assertEquals(CouponErrorCode.CODE_CANCELLED,
                err(() -> merchant.approve(staff1.getId(), first.getRedemptionId(), first.getCode(), false)));
        assertEquals(1, jdbc.queryForObject("select count(*) from coupon_redemption where coupon_id=? and status='PENDING'",
                Integer.class, id));

        redemption.cancel(owner.getId(), id);
        redemption.cancel(owner.getId(), id); // 다시 눌러도 그대로
        assertEquals(RedemptionStatus.CANCELLED, redemption.current(owner.getId(), id).getStatus());
        assertEquals(CouponErrorCode.CODE_CANCELLED,
                err(() -> merchant.approve(staff1.getId(), second.getRedemptionId(), second.getCode(), false)));

        var third = redemption.start(owner.getId(), id);
        jdbc.update("update coupon_redemption set expires_at = ? where id=?", LocalDateTime.now().minusSeconds(1), third.getRedemptionId());
        assertEquals(RedemptionStatus.EXPIRED, redemption.current(owner.getId(), id).getStatus());
        assertEquals(CouponErrorCode.CODE_EXPIRED, err(() -> merchant.verify(staff1.getId(), third.getCode())));
        assertEquals(CouponErrorCode.CODE_EXPIRED,
                err(() -> merchant.approve(staff1.getId(), third.getRedemptionId(), third.getCode(), false)));
        assertFalse(used(id));
        // 다시 받으면 새 코드로 승인 가능
        var fourth = redemption.start(owner.getId(), id);
        merchant.approve(staff1.getId(), fourth.getRedemptionId(), fourth.getCode(), false);
        assertTrue(used(id));
    }

    @Test
    void otherMerchantNonStaffAndWrongCodeAreRejectedWithoutChange() {
        long id = coupon();
        jdbc.update("update member_coupon set merchant_id=? where id=?", m1, id);
        var r = redemption.start(owner.getId(), id);
        assertEquals(CouponErrorCode.CODE_NOT_FOUND, err(() -> merchant.verify(staff2.getId(), r.getCode())));
        assertEquals(CouponErrorCode.CODE_NOT_FOUND, err(() -> merchant.approve(staff2.getId(), r.getRedemptionId(), r.getCode(), false)));
        var stranger = member("손님");
        assertEquals(CouponErrorCode.NOT_MERCHANT_STAFF, err(() -> merchant.verify(stranger.getId(), r.getCode())));
        assertEquals(CouponErrorCode.NOT_MERCHANT_STAFF, err(() -> merchant.approve(owner.getId(), r.getRedemptionId(), r.getCode(), false)));
        String wrong = r.getCode().equals("000000") ? "000001" : "000000";
        assertEquals(CouponErrorCode.CODE_NOT_FOUND, err(() -> merchant.approve(staff1.getId(), r.getRedemptionId(), wrong, false)));
        assertEquals(CouponErrorCode.COUPON_NOT_FOUND, err(() -> redemption.start(stranger.getId(), id)), "남의 쿠폰");
        assertFalse(used(id));
        assertEquals(RedemptionStatus.PENDING, redemption.current(owner.getId(), id).getStatus());
        // 가맹점 전용 쿠폰은 예전 본인 사용 처리로 쓸 수 없다
        var e = assertThrows(ResponseStatusException.class, () -> coupons.use(owner.getId(), id));
        assertEquals(409, e.getStatusCode().value());
        merchant.approve(staff1.getId(), r.getRedemptionId(), r.getCode(), false);
        assertTrue(used(id));
    }

    @Test
    void usageConditionsBlockCodeAndApproval() {
        long notYet = coupon();
        jdbc.update("update member_coupon set valid_from=? where id=?", LocalDate.now().plusDays(1), notYet);
        assertEquals(CouponErrorCode.COUPON_NOT_STARTED, err(() -> redemption.start(owner.getId(), notYet)));

        long expired = coupon();
        jdbc.update("update member_coupon set expires_at=? where id=?", LocalDate.now().minusDays(1), expired);
        assertEquals(CouponErrorCode.COUPON_EXPIRED, err(() -> redemption.start(owner.getId(), expired)));

        long hours = coupon();
        LocalTime t = LocalTime.now();
        jdbc.update("update member_coupon set usable_from=?, usable_until=? where id=?", t.plusHours(2), t.plusHours(3), hours);
        if (!t.plusHours(2).isBefore(t)) // 자정 근처가 아니면 지금은 시간대 밖
            assertEquals(CouponErrorCode.COUPON_OUTSIDE_HOURS, err(() -> redemption.start(owner.getId(), hours)));

        long minOrder = coupon();
        jdbc.update("update member_coupon set min_order_amount=12000 where id=?", minOrder);
        var r = redemption.start(owner.getId(), minOrder);
        assertEquals(12000, merchant.verify(staff1.getId(), r.getCode()).getMinOrderAmount());
        assertEquals(CouponErrorCode.MIN_ORDER_NOT_CONFIRMED,
                err(() -> merchant.approve(staff1.getId(), r.getRedemptionId(), r.getCode(), false)));
        assertFalse(used(minOrder));
        merchant.approve(staff1.getId(), r.getRedemptionId(), r.getCode(), true);
        assertTrue(used(minOrder));
        assertEquals(0, jdbc.queryForObject("select count(*) from coupon_redemption where coupon_id in (?,?,?)",
                Integer.class, notYet, expired, hours), "거절된 쿠폰에는 코드가 생기지 않음");
    }

    @Test
    void databaseKeepsOnePendingCodeAndOneApprovalPerCoupon() {
        long a = coupon(), b = coupon();
        var r = redemption.start(owner.getId(), a);
        // 같은 숫자를 다른 쿠폰에 PENDING 으로 넣으면 유일 키가 막는다
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "insert into coupon_redemption(coupon_id, member_id, code, status, expires_at, created_at, updated_at) "
                        + "values (?, ?, ?, 'PENDING', now(6), now(6), now(6))", b, owner.getId(), r.getCode()));
        // 같은 쿠폰에 PENDING 두 개도 막는다
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "insert into coupon_redemption(coupon_id, member_id, code, status, expires_at, created_at, updated_at) "
                        + "values (?, ?, '999999', 'PENDING', now(6), now(6), now(6))", a, owner.getId()));
        // 같은 쿠폰에 APPROVED 두 개도 막는다
        jdbc.update("insert into coupon_redemption(coupon_id, member_id, code, status, expires_at, created_at, updated_at) "
                + "values (?, ?, '111111', 'APPROVED', now(6), now(6), now(6))", b, owner.getId());
        assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
                "insert into coupon_redemption(coupon_id, member_id, code, status, expires_at, created_at, updated_at) "
                        + "values (?, ?, '222222', 'APPROVED', now(6), now(6), now(6))", b, owner.getId()));
        List<String> statuses = jdbc.queryForList("select status from coupon_redemption where coupon_id=?", String.class, a);
        assertEquals(List.of("PENDING"), statuses);
    }

    /** 탈퇴 정리: 사용 코드가 쿠폰을 가리켜도 쿠폰과 함께 지워지고, 직원 등록도 지워진다 */
    @Test
    void withdrawalErasesRedemptionsBeforeCouponsAndStaffRow() {
        long id = coupon();
        redemption.start(owner.getId(), id);
        new org.springframework.transaction.support.TransactionTemplate(tm).executeWithoutResult(s -> {
            eraser.erase(owner.getId());
            eraser.erase(staff1.getId());
        });
        assertEquals(0, jdbc.queryForObject("select count(*) from coupon_redemption where member_id=?", Integer.class, owner.getId()));
        assertEquals(0, jdbc.queryForObject("select count(*) from member_coupon where member_id=?", Integer.class, owner.getId()));
        assertEquals(0, jdbc.queryForObject("select count(*) from merchant_staff where member_id=?", Integer.class, staff1.getId()));
        assertEquals(CouponErrorCode.NOT_MERCHANT_STAFF, err(() -> merchant.me(staff1.getId())));
    }

    @Test
    void staffCannotApproveOwnCoupon() {
        long id = coupons.issueRewardCoupon(staff1.getId(), "WEEK").getCouponId();
        var r = redemption.start(staff1.getId(), id);
        assertEquals(CouponErrorCode.OWN_COUPON, err(() -> merchant.verify(staff1.getId(), r.getCode())));
        assertEquals(CouponErrorCode.OWN_COUPON, err(() -> merchant.approve(staff1.getId(), r.getRedemptionId(), r.getCode(), false)));
        assertFalse(used(id));
        merchant.approve(staff1b.getId(), r.getRedemptionId(), r.getCode(), false);
        assertTrue(used(id), "다른 직원은 승인할 수 있다");
    }

    @Test
    void tenWrongCodesInAMinuteLockStaffOutEvenForTheRightCode() {
        var r = redemption.start(owner.getId(), coupon());
        // 다른 시험이 남긴 쓰는 중 코드와 우연히 겹치지 않게
        jdbc.update("update coupon_redemption set status='CANCELLED' where status='PENDING' and id<>?", r.getRedemptionId());
        int wrong = 0;
        for (int n = 0; wrong < 10; n++) {
            String guess = String.format("%06d", n);
            if (guess.equals(r.getCode())) continue;
            assertEquals(CouponErrorCode.CODE_NOT_FOUND, err(() -> merchant.verify(staff2.getId(), guess)));
            wrong++;
        }
        assertEquals(CouponErrorCode.TOO_MANY_CODE_ATTEMPTS, err(() -> merchant.verify(staff2.getId(), r.getCode())));
        assertEquals(CouponErrorCode.TOO_MANY_CODE_ATTEMPTS,
                err(() -> merchant.approve(staff2.getId(), r.getRedemptionId(), r.getCode(), false)));
        // 다른 직원은 막히지 않는다
        assertEquals(r.getRedemptionId(), merchant.verify(staff1.getId(), r.getCode()).getRedemptionId());
    }

    // 쓰는 중 코드가 하나도 없을 때 여러 회원이 동시에 코드를 받아도 교착 없이 모두 받는다(리뷰 R1)
    @Test
    void manyMembersRequestingCodesAtOnceAllSucceed() throws Exception {
        jdbc.update("update coupon_redemption set status='CANCELLED' where status='PENDING'");
        int n = 30;
        List<MemberEntity> people = new ArrayList<>();
        List<Long> ids = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            var m = member("동시" + i);
            people.add(m);
            ids.add(coupons.issueRewardCoupon(m.getId(), "WEEK").getCouponId());
        }
        var pool = Executors.newFixedThreadPool(n);
        // 세 번 돌린다. 둘째부터는 앞 판 코드가 시간이 지난 PENDING 으로 남아 있다(예전엔 이 행들을 서로 잠가 교착)
        for (int round = 0; round < 3; round++) {
            jdbc.update("update coupon_redemption set expires_at = ? where status='PENDING'", LocalDateTime.now().minusSeconds(1));
            var go = new CountDownLatch(1);
            List<Future<?>> fs = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                final int k = i;
                fs.add(pool.submit(() -> { go.await(); return redemption.start(people.get(k).getId(), ids.get(k)); }));
            }
            go.countDown();
            for (var f : fs) {
                try { assertNotNull(f.get(60, TimeUnit.SECONDS)); }
                catch (ExecutionException e) { fail("round " + round + ": " + (e.getCause() instanceof CustomException c ? c.getBaseError() : e.getCause())); }
            }
            assertEquals(n, jdbc.queryForObject("select count(*) from coupon_redemption where status='PENDING'", Integer.class)); // 앞 판 코드는 새 코드로 취소됨
        }
        pool.shutdown();
    }

    @Test
    void expirerMarksOnlyCodesWhoseTimeIsUp() {
        jdbc.update("update coupon_redemption set status='CANCELLED' where status='PENDING'");
        var a = member("만료정리가");
        var b = member("만료정리나");
        Long ca = coupons.issueRewardCoupon(a.getId(), "WEEK").getCouponId();
        Long cb = coupons.issueRewardCoupon(b.getId(), "WEEK").getCouponId();
        var old = redemption.start(a.getId(), ca);
        var live = redemption.start(b.getId(), cb);
        jdbc.update("update coupon_redemption set expires_at = ? where id=?", LocalDateTime.now().minusSeconds(1), old.getRedemptionId());
        expirer.expire();
        assertEquals("EXPIRED", jdbc.queryForObject("select status from coupon_redemption where id=?", String.class, old.getRedemptionId()));
        assertEquals("PENDING", jdbc.queryForObject("select status from coupon_redemption where id=?", String.class, live.getRedemptionId()));
    }
}
