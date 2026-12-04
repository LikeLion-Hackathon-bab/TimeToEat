package com.example.timetoeat.domain.recommendation.repository;

import com.example.timetoeat.domain.recommendation.entity.MenuRecommendation;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface MenuRecommendationRepository extends JpaRepository<MenuRecommendation, Long> {

    /** 같은 요청의 최근 결과(캐시). idx_mr_member_created 로 회원의 최근 몇 행만 읽는다. */
    Optional<MenuRecommendation> findFirstByMemberIdAndRequestHashAndCreatedAtGreaterThanEqualOrderByIdDesc(
            Long memberId, String requestHash, LocalDateTime since);

    /** 다시 추천 때 방금 보여 준 메뉴를 알려고 회원의 최근 추천 몇 행만 읽는다. */
    List<MenuRecommendation> findTop3ByMemberIdAndCreatedAtGreaterThanEqualOrderByIdDesc(Long memberId, LocalDateTime since);

    Optional<MenuRecommendation> findByIdAndMemberId(Long id, Long memberId);

    /** 같은 추천의 선택·피드백을 차례로 처리한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<MenuRecommendation> findForUpdateByIdAndMemberId(Long id, Long memberId);

    Page<MenuRecommendation> findByMemberIdOrderByCreatedAtDescIdDesc(Long memberId, Pageable pageable);

    @Query("select r.id from MenuRecommendation r where r.createdAt < :cutoff order by r.id")
    List<Long> findIdsCreatedBefore(@Param("cutoff") LocalDateTime cutoff, Pageable pageable);
}
