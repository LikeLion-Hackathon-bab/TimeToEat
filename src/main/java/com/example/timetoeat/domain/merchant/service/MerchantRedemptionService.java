package com.example.timetoeat.domain.merchant.service;

import com.example.timetoeat.domain.coupon.entity.CouponRedemption;
import com.example.timetoeat.domain.coupon.entity.MemberCoupon;
import com.example.timetoeat.domain.coupon.entity.RedemptionStatus;
import com.example.timetoeat.domain.coupon.exception.CouponErrorCode;
import com.example.timetoeat.domain.coupon.repository.CouponRedemptionRepository;
import com.example.timetoeat.domain.coupon.repository.MemberCouponRepository;
import com.example.timetoeat.domain.coupon.service.CouponRules;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.merchant.dto.MerchantDtos.*;
import com.example.timetoeat.domain.merchant.entity.MerchantStaff;
import com.example.timetoeat.domain.merchant.entity.MerchantStatus;
import com.example.timetoeat.domain.merchant.exception.OwnerErrorCode;
import com.example.timetoeat.domain.merchant.repository.MerchantStaffRepository;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 가맹점 직원 쪽 쿠폰 확인·승인(#355).
 * 승인은 한 트랜잭션에서: 쿠폰 행 잠금 → 사용 코드 조건부 UPDATE(PENDING·시간 남음) → 쿠폰 조건부 UPDATE(사용 전).
 * 두 단말이 동시에 눌러도 쿠폰 행 잠금에서 한 줄로 서고, 뒤의 요청은 이미 승인된 코드로 409 를 받는다.
 * 잠금 순서는 회원 쪽 코드 받기와 같다(쿠폰 → 사용 코드).
 * 다른 가맹점 전용 쿠폰의 코드는 없는 코드와 같은 404 로 답해 쿠폰 내용을 보이지 않는다.
 */
@Service
@RequiredArgsConstructor
@Transactional
public class MerchantRedemptionService {

    private final MerchantStaffRepository staffs;
    private final CouponRedemptionRepository redemptions;
    private final MemberCouponRepository coupons;
    private final MemberJpaRepository members;
    private final StaffCodeAttemptLimiter attempts;
    private final Clock clock;

    @Transactional(readOnly = true)
    public MeResponse me(Long memberId) {
        MerchantStaff s = staff(memberId);
        return new MeResponse(s.getMerchant().getId(), s.getMerchant().getName());
    }

    /** 코드 확인. 상태를 바꾸지 않는다 */
    @Transactional(readOnly = true)
    public VerifyResponse verify(Long memberId, String rawCode) {
        MerchantStaff s = staff(memberId);
        attempts.check(memberId);
        String code = normalize(rawCode);
        CouponRedemption r = redemptions.findPendingByCode(code)
                .orElseThrow(() -> notFound(memberId));
        LocalDateTime now = LocalDateTime.now(clock);
        if (r.statusAt(now) == RedemptionStatus.EXPIRED) throw new CustomException(CouponErrorCode.CODE_EXPIRED);
        MemberCoupon c = coupons.findById(r.getCouponId())
                .orElseThrow(() -> notFound(memberId));
        if (!acceptedHere(c, s)) throw notFound(memberId);
        // 직원이 자기 쿠폰을 스스로 승인하지 못하게
        if (c.getMember().getId().equals(memberId)) throw new CustomException(CouponErrorCode.OWN_COUPON);
        CouponErrorCode reason = CouponRules.unusableReason(c, now);
        return new VerifyResponse(r.getId(), r.getCode(), c.getTitle(), c.getShopName(), c.getConditionText(),
                c.getExpiresAt(), r.getExpiresAt(), Math.max(0, Duration.between(now, r.getExpiresAt()).toSeconds()),
                CouponRules.maskName(c.getMember().getUsername()), c.getValidFrom(), c.getUsableFrom(), c.getUsableUntil(),
                c.getMinOrderAmount(), reason == null, reason == null ? null : reason.getMessage());
    }

    /** 승인 = 쿠폰 사용 처리. 정확히 한 번만 성공한다 */
    public ApproveResponse approve(Long memberId, Long redemptionId, String rawCode, boolean minOrderConfirmed) {
        MerchantStaff s = staff(memberId);
        attempts.check(memberId);
        String code = normalize(rawCode);
        CouponRedemption r = redemptions.findById(redemptionId)
                .filter(x -> x.getCode().equals(code))   // 번호만 바꿔 남의 코드를 승인하지 못하게 코드도 맞아야 한다
                .orElseThrow(() -> notFound(memberId));
        MemberCoupon c = coupons.findByIdForUpdate(r.getCouponId())
                .orElseThrow(() -> notFound(memberId));
        if (!acceptedHere(c, s)) throw notFound(memberId);
        // 직원이 자기 쿠폰을 스스로 승인하지 못하게
        if (c.getMember().getId().equals(memberId)) throw new CustomException(CouponErrorCode.OWN_COUPON);
        Long ownerId = c.getMember().getId();
        String title = c.getTitle();
        String ownerName = CouponRules.maskName(c.getMember().getUsername());
        LocalDateTime now = LocalDateTime.now(clock);

        if (c.isUsed()) throw new CustomException(whyNotPending(redemptionId, CouponErrorCode.COUPON_ALREADY_USED));
        CouponRules.checkUsable(c, now);
        if (c.getMinOrderAmount() != null && !minOrderConfirmed)
            throw new CustomException(CouponErrorCode.MIN_ORDER_NOT_CONFIRMED);

        if (redemptions.approveIfPending(redemptionId, now, memberId, s.getMerchant().getId()) != 1)
            throw new CustomException(whyNotPending(redemptionId, CouponErrorCode.CODE_EXPIRED));
        if (coupons.markUsedIfUnused(r.getCouponId(), ownerId, now) != 1)
            throw new CustomException(CouponErrorCode.COUPON_ALREADY_USED); // 위 승인도 함께 롤백
        return new ApproveResponse(redemptionId, title, ownerName, now);
    }

    /** 오늘(또는 고른 날) 우리 가맹점에서 승인한 사용 내역 */
    @Transactional(readOnly = true)
    public HistoryResponse history(Long memberId, LocalDate date) {
        MerchantStaff s = staff(memberId);
        LocalDate day = date != null ? date : LocalDate.now(clock);
        var rows = redemptions.findApprovedByMerchantBetween(s.getMerchant().getId(), day.atStartOfDay(), day.plusDays(1).atStartOfDay());
        Map<Long, MemberCoupon> byId = coupons.findAllById(rows.stream().map(CouponRedemption::getCouponId).toList())
                .stream().collect(Collectors.toMap(MemberCoupon::getId, Function.identity()));
        // 승인한 직원과 쿠폰 주인 이름을 한 번에 읽는다. c.getMember().getId() 는 프록시 id 라 SQL 이 나가지 않는다.
        // 쿠폰 주인을 c.getMember().getUsername() 으로 하나씩 읽으면 승인 건수만큼 SQL 이 늘었다.
        List<Long> memberIds = Stream.concat(rows.stream().map(CouponRedemption::getApprovedById),
                        byId.values().stream().map(c -> c.getMember().getId()))
                .filter(Objects::nonNull).distinct().toList();
        Map<Long, String> names = members.findAllById(memberIds)
                .stream().collect(Collectors.toMap(MemberEntity::getId, MemberEntity::getUsername, (a, b) -> a));
        var items = rows.stream().map(r -> {
            MemberCoupon c = byId.get(r.getCouponId());
            String owner = c == null ? null : names.get(c.getMember().getId());
            return new HistoryItem(r.getId(), c == null ? "쿠폰" : c.getTitle(),
                    CouponRules.maskName(owner),
                    names.getOrDefault(r.getApprovedById(), "직원"), r.getApprovedAt());
        }).toList();
        return new HistoryResponse(s.getMerchant().getName(), day, items.size(), items);
    }

    /** 없는 코드(다른 가맹점 코드 포함)는 실패로 센다. 6자리 코드를 차례로 넣어 맞히지 못하게 */
    private CustomException notFound(Long memberId) {
        attempts.fail(memberId);
        return new CustomException(CouponErrorCode.CODE_NOT_FOUND);
    }

    private MerchantStaff staff(Long memberId) {
        if (memberId == null) throw new CustomException(CouponErrorCode.NOT_MERCHANT_STAFF);
        MerchantStaff s = staffs.findByMemberId(memberId).orElseThrow(() -> new CustomException(CouponErrorCode.NOT_MERCHANT_STAFF));
        // 정지된 가게는 쿠폰도 받지 못한다(#805). 승인 전 가게에는 직원이 붙지 않지만 혹시 붙어 있어도 막는다
        if (s.getMerchant().getStatus() == MerchantStatus.SUSPENDED) throw new CustomException(OwnerErrorCode.MERCHANT_SUSPENDED);
        if (!s.getMerchant().isApproved()) throw new CustomException(CouponErrorCode.NOT_MERCHANT_STAFF);
        return s;
    }

    private static boolean acceptedHere(MemberCoupon c, MerchantStaff s) {
        return c.getMerchantId() == null || c.getMerchantId().equals(s.getMerchant().getId());
    }

    private CouponErrorCode whyNotPending(Long redemptionId, CouponErrorCode fallback) {
        String status = redemptions.lockedStatusOf(redemptionId);
        if (RedemptionStatus.APPROVED.name().equals(status)) return CouponErrorCode.CODE_ALREADY_APPROVED;
        if (RedemptionStatus.CANCELLED.name().equals(status)) return CouponErrorCode.CODE_CANCELLED;
        if (RedemptionStatus.EXPIRED.name().equals(status)) return CouponErrorCode.CODE_EXPIRED;
        return fallback;
    }

    private static String normalize(String code) {
        return code == null ? "" : code.strip();
    }
}
