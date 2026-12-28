package com.example.timetoeat.domain.merchant.repository;

import com.example.timetoeat.domain.merchant.entity.OwnerApplication;
import com.example.timetoeat.domain.merchant.entity.OwnerApplicationStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface OwnerApplicationRepository extends JpaRepository<OwnerApplication, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from OwnerApplication a join fetch a.merchant where a.id = :id")
    Optional<OwnerApplication> findByIdForUpdate(@Param("id") Long id);

    /** 회원의 가장 최근 신청 */
    @Query("select a from OwnerApplication a join fetch a.merchant where a.memberId = :memberId order by a.id desc limit 1")
    Optional<OwnerApplication> findLatestByMemberId(@Param("memberId") Long memberId);

    boolean existsByMemberIdAndStatus(Long memberId, OwnerApplicationStatus status);

    @Query(value = "select a from OwnerApplication a join fetch a.merchant where (:status is null or a.status = :status) order by a.id desc",
            countQuery = "select count(a) from OwnerApplication a where (:status is null or a.status = :status)")
    Page<OwnerApplication> findForAdmin(@Param("status") OwnerApplicationStatus status, Pageable pageable);

    /** 같은 사업자번호로 들어온 다른 신청 수(중복 신청 확인용) */
    @Query("select count(a) from OwnerApplication a where a.businessNumberHash = :hash and a.id <> :id")
    long countSameBusiness(@Param("hash") String hash, @Param("id") Long id);

    /** 결정 뒤 기간이 지나 등록증 사진을 지울 신청 */
    @Query("select a from OwnerApplication a where a.decidedAt is not null and a.decidedAt < :before "
            + "and a.certificateImageUrl is not null order by a.id")
    java.util.List<OwnerApplication> findCertificatesDue(@Param("before") LocalDateTime before, Pageable pageable);

    /** 저장소에서 지운 뒤 사진 주소를 끊는다 */
    @org.springframework.transaction.annotation.Transactional
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update OwnerApplication a set a.certificateImageUrl = null, a.certificatePurgedAt = :now "
            + "where a.id = :id and a.certificateImageUrl is not null")
    int markCertificatePurged(@Param("id") Long id, @Param("now") LocalDateTime now);
}
