package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.ArticleFeedHide;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;

public interface ArticleFeedHideRepository extends JpaRepository<ArticleFeedHide, Long> {

    /** 이미 숨겼으면 아무것도 하지 않는다(유일 키). 여러 번 눌러도 행은 하나. */
    @Modifying
    @Query(value = "insert ignore into article_feed_hide (member_id, article_id, created_at) values (:memberId, :articleId, :now)",
            nativeQuery = true)
    int insertIfAbsent(@Param("memberId") Long memberId, @Param("articleId") Long articleId, @Param("now") LocalDateTime now);

    @Modifying
    @Query("delete from ArticleFeedHide h where h.member.id = :memberId and h.article.id = :articleId")
    int deleteByMemberAndArticle(@Param("memberId") Long memberId, @Param("articleId") Long articleId);

    boolean existsByMember_IdAndArticle_Id(Long memberId, Long articleId);
}
