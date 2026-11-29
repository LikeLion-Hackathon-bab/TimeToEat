package com.example.timetoeat.domain.recommendation.repository;

import com.example.timetoeat.domain.recommendation.entity.FeedbackType;
import com.example.timetoeat.domain.recommendation.entity.MenuRecommendationFeedback;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MenuRecommendationFeedbackRepository extends JpaRepository<MenuRecommendationFeedback, Long> {

    /** since 이후 '관심 없음'으로 고른 코드(다음 추천에서 뺀다). */
    @Query("select distinct f.code from MenuRecommendationFeedback f "
            + "where f.memberId = :memberId and f.type = :type and f.createdAt >= :since")
    List<String> findCodesSince(@Param("memberId") Long memberId, @Param("type") FeedbackType type,
                                @Param("since") LocalDateTime since);

    List<MenuRecommendationFeedback> findByRecommendationIdOrderByIdAsc(Long recommendationId);

    List<MenuRecommendationFeedback> findByRecommendationIdInAndTypeIn(Collection<Long> recommendationIds, Collection<FeedbackType> types);

    Optional<MenuRecommendationFeedback> findByRecommendationIdAndTypeAndCode(Long recommendationId, FeedbackType type, String code);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from MenuRecommendationFeedback f where f.recommendationId = :id and f.type in :types")
    int deleteByRecommendationAndTypes(@Param("id") Long recommendationId, @Param("types") Collection<FeedbackType> types);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from MenuRecommendationFeedback f where f.recommendationId = :id and f.type = :type and f.code = :code")
    int deleteOne(@Param("id") Long recommendationId, @Param("type") FeedbackType type, @Param("code") String code);

    @Modifying
    @Query("delete from MenuRecommendationFeedback f where f.recommendationId in :ids")
    int deleteByRecommendationIds(@Param("ids") Collection<Long> recommendationIds);
}
