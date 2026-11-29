package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.ArticleComment;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ArticleCommentRepository extends JpaRepository<ArticleComment, Long> {

    // 댓글 (대댓글 X) 오름차순, 루트 댓글 한 번에
    @EntityGraph(attributePaths = {"author","parentComment"})
    List<ArticleComment> findByArticle_IdAndParentCommentIsNullOrderByIdAsc(Long articleId);

    // 여러 parentId에 대한 대댓글을 한 번에
    @EntityGraph(attributePaths = {"author","parentComment"})
    List<ArticleComment> findByParentComment_IdInOrderByIdAsc(Collection<Long> parentIds);

    // 특정 댓글의 대댓글 오름차순
    List<ArticleComment> findByParentComment_IdOrderByIdAsc(Long parentCommentId);

    // 본인 댓글인지 권한 확인
    boolean existsByIdAndAuthor_Id(Long commentId, Long authorId);

    // 특정 댓글(parentComment)에 달린 대댓글 개수 반환
    long countByParentComment_Id(Long parentCommentId);

    /** 잠금 없이 댓글의 글 id만 읽는다. 삭제는 이 글 행을 먼저 잠근다. */
    @Query("select c.article.id from ArticleComment c where c.id = :id")
    Optional<Long> findArticleIdById(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ArticleComment c where c.id = :id")
    Optional<ArticleComment> findByIdForUpdate(@Param("id") Long id);

    /** 잠금 읽기로 센다. 일반 count 는 트랜잭션 첫 조회 때의 스냅숏이라 방금 달린 답글을 못 본다. */
    @Query(value = "select count(*) from article_comment where parent_id = :id for update", nativeQuery = true)
    long countRepliesForUpdate(@Param("id") Long id);

    /** 관리자 숨김·복구. 이 칸만 바꾼다. */
    @org.springframework.data.jpa.repository.Modifying(flushAutomatically = true)
    @Query("update ArticleComment c set c.hiddenAt = :at where c.id = :id")
    int updateHiddenAt(@Param("id") Long id, @Param("at") java.time.LocalDateTime at);
}
