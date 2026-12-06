package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.Article;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface ArticleRepository extends JpaRepository<Article, Long> {

    // 지금 글 사진 주소. 늦게 끝난 메뉴 인식이 바뀌기 전 사진 것인지 볼 때 쓴다(#423).
    @Query("select a.imageUrl from Article a where a.id = :id")
    Optional<String> findImageUrlById(@Param("id") Long id);

    // 홈 피드(F09): 주어진 작성자들(나 + 친구)의 생성 24h 이내 글 + 최신순. from·to 둘 다 포함한다.
    // to(지금)보다 뒤에 만든 글은 뺀다. 서버 시계가 어긋나 미래 시각으로 저장된 글이 맨 위에 뜨지 않게 한다.
    // 내 글은 공개 범위와 상관없이, 친구 글은 친구 공개(FRIENDS)만 보인다(#347). 내가 숨긴 글은 뺀다(#348).
    @EntityGraph(attributePaths = "author")
    @Query(value = """
            select a from Article a
            where a.author.id in :authorIds
              and a.createdAt between :from and :to
              and a.hiddenAt is null
              and (a.author.id = :meId
                   or a.visibility = com.example.timetoeat.domain.article.entity.ArticleVisibility.FRIENDS)
              and not exists (select 1 from ArticleFeedHide h where h.article = a and h.member.id = :meId)
            """,
            countQuery = """
            select count(a) from Article a
            where a.author.id in :authorIds
              and a.createdAt between :from and :to
              and a.hiddenAt is null
              and (a.author.id = :meId
                   or a.visibility = com.example.timetoeat.domain.article.entity.ArticleVisibility.FRIENDS)
              and not exists (select 1 from ArticleFeedHide h where h.article = a and h.member.id = :meId)
            """)
    Page<Article> findHomeFeed(@Param("meId") Long meId, @Param("authorIds") Collection<Long> authorIds,
                               @Param("from") LocalDateTime from, @Param("to") LocalDateTime to, Pageable pageable);

    // 프로필(내 밥그릇 포함): 특정 작성자의 전체 글 + 최신순
    @EntityGraph(attributePaths = "author")
    Page<Article> findByAuthor_IdAndHiddenAtIsNull(Long authorId, Pageable pageable);

    // 친구가 보는 밥그릇: 나만 보기 글은 뺀다(#347)
    @EntityGraph(attributePaths = "author")
    Page<Article> findByAuthor_IdAndVisibilityAndHiddenAtIsNull(Long authorId, com.example.timetoeat.domain.article.entity.ArticleVisibility visibility,
                                               Pageable pageable);

    /** 공개 범위만 바꾼다. 좋아요·댓글 수와 @Version 을 건드리지 않는다. 글쓴이 글이 아니면 0. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update Article a set a.visibility = :visibility where a.id = :id and a.author.id = :authorId")
    int updateVisibility(@Param("id") Long id, @Param("authorId") Long authorId,
                         @Param("visibility") com.example.timetoeat.domain.article.entity.ArticleVisibility visibility);

    // 내 식사 목록(#357): 특정 작성자의 글 중 식사 날짜가 기간 안(양끝 포함)
    @EntityGraph(attributePaths = "author")
    Page<Article> findByAuthor_IdAndMealDateBetweenAndHiddenAtIsNull(Long authorId, LocalDate from, LocalDate to, Pageable pageable);

    // 내가 태그를 수락한 남의 글(#357, 수락 전·거절은 빠짐). from/to 가 null 이면 기간 제한 없음. 나만 보기 글(#347)과 차단 관계(어느 쪽이든)인 작성자의 글은 뺀다
    @EntityGraph(attributePaths = "author")
    @Query(value = """
            select a from Article a
            where a.author.id <> :memberId
              and a.hiddenAt is null
              and exists (select t.id from ArticleTag t where t.article = a and t.taggedMember.id = :memberId and t.status = com.example.timetoeat.domain.article.entity.TagStatus.ACCEPTED)
              and a.visibility = com.example.timetoeat.domain.article.entity.ArticleVisibility.FRIENDS
              and not exists (select mb.blockerId from MemberBlock mb
                  where (mb.blockerId = :memberId and mb.blockedId = a.author.id)
                     or (mb.blockerId = a.author.id and mb.blockedId = :memberId))
              and (:from is null or a.mealDate >= :from)
              and (:to is null or a.mealDate <= :to)
            """,
            countQuery = """
            select count(a) from Article a
            where a.author.id <> :memberId
              and a.hiddenAt is null
              and exists (select t.id from ArticleTag t where t.article = a and t.taggedMember.id = :memberId and t.status = com.example.timetoeat.domain.article.entity.TagStatus.ACCEPTED)
              and a.visibility = com.example.timetoeat.domain.article.entity.ArticleVisibility.FRIENDS
              and not exists (select mb.blockerId from MemberBlock mb
                  where (mb.blockerId = :memberId and mb.blockedId = a.author.id)
                     or (mb.blockerId = a.author.id and mb.blockedId = :memberId))
              and (:from is null or a.mealDate >= :from)
              and (:to is null or a.mealDate <= :to)
            """)
    Page<Article> findTaggedArticles(@Param("memberId") Long memberId, @Param("from") LocalDate from,
                                     @Param("to") LocalDate to, Pageable pageable);

    @EntityGraph(attributePaths = "author")
    Optional<Article> findById(Long id);

    // 같은 작성 요청(Idempotency-Key)으로 이미 만든 글의 id
    @Query("select a.id from Article a where a.author.id = :authorId and a.idempotencyKey = :key")
    Optional<Long> findIdByAuthorIdAndIdempotencyKey(@Param("authorId") Long authorId, @Param("key") String key);

    // 삭제 권한 확인 (글 작성자인지)
    boolean existsByIdAndAuthor_Id(Long articleId, Long authorId);

    /**
     * 이 기간(양 끝 포함)에 식사로 확인된 글이 있는지. 추천 보상의 첫 식사 인증 확인(#354).
     * 식사로 확인된 글: 숨김이 아니고, 글쓴이 식사 기록이 있다(사진에서 음식을 찾았거나 글쓴이가 메뉴를 고름).
     */
    @Query("select case when count(a) > 0 then true else false end from Article a where a.author.id = :authorId "
            + "and a.createdAt >= :from and a.createdAt <= :to and a.hiddenAt is null "
            + "and exists (select 1 from MealLog m where m.article = a and m.member.id = :authorId)")
    boolean existsMealVerifiedBetween(@Param("authorId") Long authorId,
                                      @Param("from") LocalDateTime fromInclusive,
                                      @Param("to") LocalDateTime toInclusive);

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

    /**
     * [from, to) 사이에 이 회원이 식사로 확인된 글을 올린 날짜(서울 날짜). 챌린지 7일·월·연속 일수를 한 번에 계산한다.
     * 날짜마다 count 를 부르면 연속 일수만큼 쿼리가 늘었다(최대 400번 넘게). (author_id, created_at) 색인으로 글을 좁히고
     * 식사 기록은 유일 키(article_id, member_id)로 본다.
     * 숨긴 글, 음식이 안 보이고 메뉴도 고르지 않은 글은 세지 않는다(아무 사진으로 보상 받기 막기).
     */
    @Query("select distinct cast(a.createdAt as LocalDate) from Article a "
            + "where a.author.id = :authorId and a.createdAt >= :from and a.createdAt < :to and a.hiddenAt is null "
            + "and exists (select 1 from MealLog m where m.article = a and m.member.id = :authorId)")
    List<LocalDate> findPostedDates(@Param("authorId") Long authorId,
                                    @Param("from") LocalDateTime fromInclusive,
                                    @Param("to") LocalDateTime toExclusive);

    // 좋아요·댓글 수는 엔티티 필드 대신 원자 UPDATE 로 바꾼다. 동시에 눌러도 @Version 충돌(500)이 나지 않고 개수가 맞는다.
    /** 관리자 숨김·복구. 이 칸만 바꿔 좋아요·댓글 수를 덮어쓰지 않는다. */
    @Modifying(flushAutomatically = true)
    @Query("update Article a set a.hiddenAt = :at where a.id = :id")
    int updateHiddenAt(@Param("id") Long id, @Param("at") java.time.LocalDateTime at);

    @Modifying(flushAutomatically = true)
    @Query("update Article a set a.likeCount = a.likeCount + 1 where a.id = :id")
    int increaseLikeCount(@Param("id") Long id);

    @Modifying(flushAutomatically = true)
    @Query("update Article a set a.likeCount = case when a.likeCount > 0 then a.likeCount - 1 else 0 end where a.id = :id")
    int decreaseLikeCount(@Param("id") Long id);

    @Modifying(flushAutomatically = true)
    @Query("update Article a set a.commentCount = a.commentCount + 1 where a.id = :id")
    int increaseCommentCount(@Param("id") Long id);

    /** 댓글 수를 실제 행 수로 맞춘다. 글 행을 잠근 뒤에 부른다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = "update article a set a.comment_count = (select count(*) from article_comment c where c.article_id = a.id and c.deleted_at is null) where a.id = :id", nativeQuery = true)
    int syncCommentCount(@Param("id") Long id);

    // 좋아요·댓글 쓰기 전에 글 행을 먼저 잠근다. 자식 행(article_like, article_comment)을 넣으면 MySQL이 외래 키 검사로
    // 글 행에 공유 잠금을 거는데, 그 뒤 개수 UPDATE가 배타 잠금을 원해 동시 요청끼리 교착(deadlock)이 났다.
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Article a where a.id = :id")
    Optional<Article> findByIdForUpdate(@Param("id") Long id);

    @Query("select a.likeCount from Article a where a.id = :id")
    Optional<Integer> findLikeCount(@Param("id") Long id);
}
