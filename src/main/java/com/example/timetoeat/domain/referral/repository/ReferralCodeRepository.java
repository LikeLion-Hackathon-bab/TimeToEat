package com.example.timetoeat.domain.referral.repository;

import com.example.timetoeat.domain.referral.entity.ReferralCode;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface ReferralCodeRepository extends JpaRepository<ReferralCode, Long> {

    boolean existsByCode(String code);

    Optional<ReferralCode> findByCode(String code);

    /** 이 회원이 이미 추천 코드를 등록했는지(회원당 1회) */
    boolean existsByUsedBy_Id(Long memberId);

    // 상대가 이미 내 코드로 가입했는지(서로 등록 막기)
    boolean existsByInviter_IdAndUsedBy_Id(Long inviterId, Long usedById);

    List<ReferralCode> findAllByInviter_IdOrderByCreatedAtDesc(Long inviterId);

    /**
     * 친구 관계: 추천 코드를 수령(used_by 채워짐)한 순간 초대한 사람과 수령한 사람은 서로 친구다(양방향, 수락 = 수령).
     * 앱에 별도 친구 테이블이 없고, 초대 링크 수령이 유일한 친구 맺기 경로다.
     */
    @Query("select r.usedBy.id from ReferralCode r where r.inviter.id = :me and r.usedBy is not null")
    List<Long> findInviteeIdsOf(@Param("me") Long memberId);

    @Query("select r.inviter.id from ReferralCode r where r.usedBy.id = :me")
    List<Long> findInviterIdsOf(@Param("me") Long memberId);

    default java.util.Set<Long> findFriendIds(Long memberId) {
        var ids = new java.util.HashSet<Long>(findInviteeIdsOf(memberId));
        ids.addAll(findInviterIdsOf(memberId));
        ids.remove(memberId);
        return ids;
    }

    /** 이 회원이 등록한 추천 관계(회원당 1개) */
    Optional<ReferralCode> findByUsedBy_Id(Long memberId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ReferralCode r where r.id = :id")
    Optional<ReferralCode> findForUpdateById(@Param("id") Long id);

    /** 아직 끝나지 않은 추천(PENDING·QUALIFIED) id. 주기 점검이 오래된 것부터 본다 */
    @Query("select r.id from ReferralCode r where r.rewardStatus in :statuses and r.id > :afterId order by r.id")
    List<Long> findIdsByRewardStatusIn(@Param("statuses") java.util.Collection<com.example.timetoeat.domain.referral.entity.ReferralRewardStatus> statuses,
                                       @Param("afterId") Long afterId,
                                       org.springframework.data.domain.Pageable page);

    /** 초대한 사람이 보상 쿠폰을 받은 추천 수(상한 확인) */
    long countByInviter_IdAndInviterCouponIdIsNotNull(Long inviterId);

    /**
     * 위와 같은 수를 잠금 읽기로 센다. 일반 읽기는 트랜잭션 처음 스냅숏을 보므로(REPEATABLE READ)
     * 같은 초대한 사람의 보상이 동시에 처리되면 방금 커밋된 쿠폰을 못 보고 상한을 넘었다(리뷰 M1).
     */
    @Query(value = "select count(*) from referral_code where inviter_id = :inviterId and inviter_coupon_id is not null for update",
            nativeQuery = true)
    long countInviterRewardsLocking(@Param("inviterId") Long inviterId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from ReferralCode r where r.code = :code")
    Optional<ReferralCode> findForUpdateByCode(@Param("code") String code);
}
