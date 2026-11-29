package com.example.timetoeat.domain.coupon.repository;

import com.example.timetoeat.domain.coupon.entity.CouponRedemption;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface CouponRedemptionRepository extends JpaRepository<CouponRedemption, Long> {

    Optional<CouponRedemption> findFirstByCouponIdOrderByIdDesc(Long couponId);

    Optional<CouponRedemption> findFirstByCouponIdAndStatusOrderByIdDesc(Long couponId,
            com.example.timetoeat.domain.coupon.entity.RedemptionStatus status);

    @Query("select r from CouponRedemption r where r.code = :code "
            + "and r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.PENDING")
    Optional<CouponRedemption> findPendingByCode(@Param("code") String code);

    /** 잠금 읽기로 지금 상태(스냅숏이 아니라 최신 커밋)를 본다. 승인이 0건일 때 이유를 가리는 데 쓴다 */
    @Query(value = "select status from coupon_redemption where id = :id for update", nativeQuery = true)
    String lockedStatusOf(@Param("id") Long id);

    boolean existsByCodeAndStatus(String code, com.example.timetoeat.domain.coupon.entity.RedemptionStatus status);

    /** 시간이 지난 PENDING 을 EXPIRED 로. 쓰고 있는 코드 유일 키에서 빠져 같은 숫자를 다시 쓸 수 있다 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CouponRedemption r set r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.EXPIRED "
            + "where r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.PENDING and r.expiresAt <= :now")
    int expirePendingBefore(@Param("now") LocalDateTime now);

    /** 이 숫자를 쥔 채 시간이 지난 PENDING 하나만 EXPIRED 로. 코드 받기 요청은 자기가 뽑은 숫자만 건드린다 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CouponRedemption r set r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.EXPIRED "
            + "where r.code = :code and r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.PENDING and r.expiresAt <= :now")
    int expireStaleCode(@Param("code") String code, @Param("now") LocalDateTime now);

    /** 이 쿠폰의 진행 중 코드를 모두 취소(새 코드를 받거나 회원이 취소) */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CouponRedemption r set r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.CANCELLED "
            + "where r.couponId = :couponId and r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.PENDING")
    int cancelPendingOf(@Param("couponId") Long couponId);

    /** 아직 PENDING 이고 시간이 남았을 때만 승인. 동시에 두 단말이 눌러도 한 건만 1을 받는다 */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update CouponRedemption r set r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.APPROVED, "
            + "r.approvedAt = :now, r.approvedById = :staffId, r.merchantId = :merchantId "
            + "where r.id = :id and r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.PENDING "
            + "and r.expiresAt > :now")
    int approveIfPending(@Param("id") Long id, @Param("now") LocalDateTime now,
                         @Param("staffId") Long staffId, @Param("merchantId") Long merchantId);

    @Query("select r from CouponRedemption r where r.merchantId = :merchantId "
            + "and r.status = com.example.timetoeat.domain.coupon.entity.RedemptionStatus.APPROVED "
            + "and r.approvedAt >= :from and r.approvedAt < :to order by r.approvedAt desc")
    List<CouponRedemption> findApprovedByMerchantBetween(@Param("merchantId") Long merchantId,
                                                          @Param("from") LocalDateTime from, @Param("to") LocalDateTime to);
}
