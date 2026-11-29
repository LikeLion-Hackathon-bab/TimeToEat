package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.ArticleLike;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ArticleLikeRepository extends JpaRepository<ArticleLike, Long> {

    // '좋아요' 현재 상태 확인(엔티티 조회)
    Optional<ArticleLike> findByArticle_IdAndMember_Id(Long articleId, Long memberId);

    // 해당 게시글에 '좋아요' 눌렀는지 여부
    boolean existsByArticle_IdAndMember_Id(Long articleId, Long memberId);

    // '좋아요' 취소
    void deleteByArticle_IdAndMember_Id(Long articleId, Long memberId);

    // 특정 회원이 주어진 게시글들 중 '좋아요'한 게시글의 ID만 골라서 반환
    @Query("select al.article.id from ArticleLike al where al.member.id = :memberId and al.article.id in :articleIds")
    List<Long> findLikedArticleIdsByMember(Long memberId, Collection<Long> articleIds);

    // 같은 회원이 거의 동시에 두 번 눌러도 유니크 충돌 예외가 트랜잭션을 망치지 않게 한다. 넣었으면 1, 이미 있으면 0.
    @Modifying(flushAutomatically = true)
    @Query(value = "insert ignore into article_like (article_id, member_id) values (:articleId, :memberId)", nativeQuery = true)
    int insertIfAbsent(@Param("articleId") Long articleId, @Param("memberId") Long memberId);

    // 지웠으면 1, 다른 요청이 먼저 지웠으면 0.
    @Modifying(flushAutomatically = true)
    @Query("delete from ArticleLike al where al.article.id = :articleId and al.member.id = :memberId")
    int deleteLike(@Param("articleId") Long articleId, @Param("memberId") Long memberId);
}
