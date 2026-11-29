package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.Article;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Optional;

public interface ArticleRepository extends JpaRepository<Article, Long> {

    // 홈 피드(F09): 주어진 작성자들(나 + 친구)의 생성 24h 이내 글 + 최신순.
    // 내 글은 공개 범위와 상관없이, 친구 글은 친구 공개(FRIENDS)만 보인다(#347). 내가 숨긴 글은 뺀다(#348).
    @EntityGraph(attributePaths = "author")
    @Query(value = """
            select a from Article a
            where a.author.id in :authorIds
              and a.createdAt >= :threshold
              and (a.author.id = :meId
                   or a.visibility = com.example.timetoeat.domain.article.entity.ArticleVisibility.FRIENDS)
              and not exists (select 1 from ArticleFeedHide h where h.article = a and h.member.id = :meId)
            """,
            countQuery = """
            select count(a) from Article a
            where a.author.id in :authorIds
              and a.createdAt >= :threshold
              and (a.author.id = :meId
                   or a.visibility = com.example.timetoeat.domain.article.entity.ArticleVisibility.FRIENDS)
              and not exists (select 1 from ArticleFeedHide h where h.article = a and h.member.id = :meId)
            """)
    Page<Article> findHomeFeed(@Param("meId") Long meId, @Param("authorIds") Collection<Long> authorIds,
                               @Param("threshold") LocalDateTime threshold, Pageable pageable);

    // 프로필(내 밥그릇 포함): 특정 작성자의 전체 글 + 최신순
    @EntityGraph(attributePaths = "author")
    Page<Article> findByAuthor_Id(Long authorId, Pageable pageable);

    // 친구가 보는 밥그릇: 나만 보기 글은 뺀다(#347)
    @EntityGraph(attributePaths = "author")
    Page<Article> findByAuthor_IdAndVisibility(Long authorId, com.example.timetoeat.domain.article.entity.ArticleVisibility visibility,
                                               Pageable pageable);

    /** 공개 범위만 바꾼다. 좋아요·댓글 수와 @Version 을 건드리지 않는다. 글쓴이 글이 아니면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Article a set a.visibility = :visibility where a.id = :id and a.author.id = :authorId")
    int updateVisibility(@Param("id") Long id, @Param("authorId") Long authorId,
                         @Param("visibility") com.example.timetoeat.domain.article.entity.ArticleVisibility visibility);

    @EntityGraph(attributePaths = "author")
    Optional<Article> findById(Long id);

    // 삭제 권한 확인 (글 작성자인지)
    boolean existsByIdAndAuthor_Id(Long articleId, Long authorId);

    // 글 ID와 작성자 ID가 모두 일치할 때만 삭제 (삭제 성공 시 1, 없으면 0 반환)
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from Article a where a.id = :articleId and a.author.id = :authorId")
    int deleteByIdAndAuthorId(@Param("articleId")Long articleId, @Param("authorId") Long authorId);

    // [start, end): 시작 포함, 끝 미포함
    long countByAuthor_IdAndCreatedAtGreaterThanEqualAndCreatedAtLessThan(
            Long authorId,
            LocalDateTime startInclusive,
            LocalDateTime endExclusive
    );

    // 좋아요·댓글 수는 엔티티 필드 대신 원자 UPDATE 로 바꾼다. 동시에 눌러도 @Version 충돌(500)이 나지 않고 개수가 맞는다.
    @Modifying(flushAutomatically = true)
    @Query("update Article a set a.likeCount = a.likeCount + 1 where a.id = :id")
    int increaseLikeCount(@Param("id") Long id);

    @Modifying(flushAutomatically = true)
    @Query("update Article a set a.likeCount = case when a.likeCount > 0 then a.likeCount - 1 else 0 end where a.id = :id")
    int decreaseLikeCount(@Param("id") Long id);

    @Modifying(flushAutomatically = true)
    @Query("update Article a set a.commentCount = a.commentCount + 1 where a.id = :id")
    int increaseCommentCount(@Param("id") Long id);

    @Modifying(flushAutomatically = true)
    @Query("update Article a set a.commentCount = case when a.commentCount > :n then a.commentCount - :n else 0 end where a.id = :id")
    int decreaseCommentCount(@Param("id") Long id, @Param("n") int n);

    // 좋아요·댓글 쓰기 전에 글 행을 먼저 잠근다. 자식 행(article_like, article_comment)을 넣으면 MySQL이 외래 키 검사로
    // 글 행에 공유 잠금을 거는데, 그 뒤 개수 UPDATE가 배타 잠금을 원해 동시 요청끼리 교착(deadlock)이 났다.
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Article a where a.id = :id")
    Optional<Article> findByIdForUpdate(@Param("id") Long id);

    @Query("select a.likeCount from Article a where a.id = :id")
    Optional<Integer> findLikeCount(@Param("id") Long id);
}
