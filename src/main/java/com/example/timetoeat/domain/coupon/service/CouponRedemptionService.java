package com.example.timetoeat.domain.coupon.service;

import com.example.timetoeat.domain.coupon.dto.response.RedemptionResponse;
import com.example.timetoeat.domain.coupon.entity.CouponRedemption;
import com.example.timetoeat.domain.coupon.entity.MemberCoupon;
import com.example.timetoeat.domain.coupon.entity.RedemptionStatus;
import com.example.timetoeat.domain.coupon.exception.CouponErrorCode;
import com.example.timetoeat.domain.coupon.repository.CouponRedemptionRepository;
import com.example.timetoeat.domain.coupon.repository.MemberCouponRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.LocalDateTime;

/**
 * 회원 쪽 쿠폰 사용 코드(#355). 코드를 받아도 쿠폰은 아직 사용 전이고, 가맹점 직원이 승인해야 사용 처리된다
 * ({@link com.example.timetoeat.domain.merchant.service.MerchantRedemptionService}).
 * 새 코드를 받으면 같은 쿠폰의 옛 코드는 CANCELLED 가 된다.
 */
@Slf4j
@Service
public class CouponRedemptionService {

    private static final SecureRandom RND = new SecureRandom();
    private static final int ISSUE_ATTEMPTS = 8;

    private final MemberCouponRepository coupons;
    private final CouponRedemptionRepository redemptions;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;

    @Value("${app.coupon.code-ttl-seconds:120}")
    private long codeTtlSeconds = 120;

    public CouponRedemptionService(MemberCouponRepository coupons, CouponRedemptionRepository redemptions,
                                   Clock clock, PlatformTransactionManager tm) {
        this.coupons = coupons;
        this.redemptions = redemptions;
        this.clock = clock;
        this.tx = new TransactionTemplate(tm);
        // 빈 범위를 고치는 UPDATE(지난 코드 만료·옛 코드 취소)가 REPEATABLE READ 에서는 간격 잠금을 잡아
        // 두 회원이 동시에 코드를 받으면 교착이 났다. READ COMMITTED 는 맞는 행만 잠근다.
        this.tx.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        this.readTx = new TransactionTemplate(tm);
        this.readTx.setReadOnly(true);
    }

    /**
     * 사용 코드 받기. 쓸 수 없는 쿠폰이면 이유별 409(사용함·만료·시작 전·시간대 밖), 남의 쿠폰은 404.
     * 다른 회원과 같은 숫자가 동시에 뽑혀 유일 키에 걸리면 새 트랜잭션으로 다시 뽑는다.
     */
    public RedemptionResponse start(Long memberId, Long couponId) {
        for (int attempt = 1; ; attempt++) {
            try {
                return tx.execute(s -> startOnce(memberId, couponId));
            } catch (DataIntegrityViolationException | PessimisticLockingFailureException retryable) {
                // 숫자가 겹쳤거나(유일 키) 잠금 대기·교착으로 밀려났다 → 잠깐 쉬고 새 트랜잭션으로 다시.
                // 이웃한 쿠폰들이 같은 유일 색인 구간에 동시에 넣으면 InnoDB 가 교착을 내므로, 쉬는 시간을 흩어 다시 겹치지 않게 한다
                if (attempt >= ISSUE_ATTEMPTS) {
                    log.warn("사용 코드 받기 {}번 실패 coupon={}", attempt, couponId, retryable);
                    throw new CustomException(CouponErrorCode.CODE_ISSUE_BUSY);
                }
                backoff(attempt);
            }
        }
    }

    private RedemptionResponse startOnce(Long memberId, Long couponId) {
        MemberCoupon coupon = lockOwned(memberId, couponId);
        LocalDateTime now = LocalDateTime.now(clock);
        CouponRules.checkUsable(coupon, now);

        redemptions.cancelPendingOf(couponId);  // 옛 코드 무효
        String code = newCode();
        // 전체 만료를 여기서 하면 여러 회원 요청이 같은 행들을 잠가 교착했다(동시 100건 중 86건 500).
        // 뽑은 숫자를 쥔 지난 코드만 풀고, 나머지는 CouponCodeExpirer 가 1분마다 정리한다.
        redemptions.expireStaleCode(code, now);
        CouponRedemption saved = redemptions.saveAndFlush(
                new CouponRedemption(couponId, memberId, code, now.plusSeconds(codeTtlSeconds)));
        return RedemptionResponse.of(saved, now);
    }

    /** 가장 최근 코드의 상태. 받은 적이 없으면 null. 화면이 몇 초마다 불러 승인을 알아챈다 */
    public RedemptionResponse current(Long memberId, Long couponId) {
        return readTx.execute(s -> {
            coupons.findByIdAndMember_Id(couponId, memberId)
                    .orElseThrow(() -> new CustomException(CouponErrorCode.COUPON_NOT_FOUND));
            return redemptions.findFirstByCouponIdOrderByIdDesc(couponId)
                    .map(r -> RedemptionResponse.of(r, LocalDateTime.now(clock)))
                    .orElse(null);
        });
    }

    /** 진행 중 코드 취소. 없으면 아무것도 하지 않는다(다시 눌러도 204) */
    public void cancel(Long memberId, Long couponId) {
        tx.executeWithoutResult(s -> {
            lockOwned(memberId, couponId);
            redemptions.cancelPendingOf(couponId);
        });
    }

    private MemberCoupon lockOwned(Long memberId, Long couponId) {
        MemberCoupon coupon = coupons.findByIdForUpdate(couponId)
                .orElseThrow(() -> new CustomException(CouponErrorCode.COUPON_NOT_FOUND));
        // 남의 쿠폰은 없는 쿠폰과 같은 404
        if (!coupon.getMember().getId().equals(memberId)) throw new CustomException(CouponErrorCode.COUPON_NOT_FOUND);
        return coupon;
    }

    private static void backoff(int attempt) {
        try {
            Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextLong(5, 20L * attempt + 10));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CustomException(CouponErrorCode.CODE_ISSUE_BUSY);
        }
    }

    private String newCode() {
        for (int i = 0; i < 20; i++) {
            String code = String.format("%06d", RND.nextInt(1_000_000));
            if (!redemptions.existsByCodeAndStatus(code, RedemptionStatus.PENDING)) return code;
        }
        throw new CustomException(CouponErrorCode.CODE_ISSUE_BUSY);
    }
}
