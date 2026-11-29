package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.MealLog;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface MealLogRepository extends JpaRepository<MealLog, Long> {

    Optional<MealLog> findByArticle_IdAndMember_Id(Long articleId, Long memberId);

    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from MealLog m where m.article.id = :articleId and m.member.id = :memberId")
    int deleteByArticleIdAndMemberId(@Param("articleId") Long articleId, @Param("memberId") Long memberId);

    // 글쓴이가 "다 아니에요"를 고르면 이 글의 기록(글쓴이·태그된 사용자)을 모두 지운다. 행은 몇 개뿐이다.
    void deleteByArticle_Id(Long articleId);

    @Query("select distinct m.code from MealLog m where m.member.id = :memberId and m.tsUtc >= :since")
    List<String> findCodesSince(@Param("memberId") Long memberId, @Param("since") Instant since);

    List<MealLog> findAllByMember_IdAndTsUtcBetweenOrderByTsUtcDesc(
            Long memberId, Instant from, Instant to
    );
}
