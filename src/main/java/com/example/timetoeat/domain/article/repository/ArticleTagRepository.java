package com.example.timetoeat.domain.article.repository;

import com.example.timetoeat.domain.article.entity.ArticleTag;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 글 태그. 태그는 수락(ACCEPTED)된 것만 "함께 먹은 사람"으로 센다.
 * 아래 조회 중 이름에 All 이 없는 것은 모두 ACCEPTED 만 돌려준다(식사 기록·밥 상태·피드·사진 목록이 이것을 쓴다).
 */
public interface ArticleTagRepository extends JpaRepository<ArticleTag, Long> {

    String ACCEPTED = "com.example.timetoeat.domain.article.entity.TagStatus.ACCEPTED";

    // 특정 게시글 ArticleTag 엔티티 전체 조회(상태 무관)
    @Query("select t from ArticleTag t join fetch t.taggedMember where t.article.id = :articleId order by t.id")
    List<ArticleTag> findByArticle_Id(@Param("articleId") Long articleId);

    // 특정 게시글의 수락된 태그 멤버 ID
    @Query("select t.taggedMember.id from ArticleTag t where t.article.id = :articleId and t.status = " + ACCEPTED)
    List<Long> findTaggedMemberIdsByArticleId(@Param("articleId") Long articleId);

    // 특정 게시글의 열린 태그(대기 PENDING + 수락 ACCEPTED) 멤버 ID. 글쓴이의 글 고치기 화면이 쓴다.
    @Query("select t.taggedMember.id from ArticleTag t where t.article.id = :articleId and t.status in ("
            + "com.example.timetoeat.domain.article.entity.TagStatus.PENDING, " + ACCEPTED + ") order by t.id")
    List<Long> findOpenTaggedMemberIdsByArticleId(@Param("articleId") Long articleId);

    // 특정 게시글에 태그된 모든 멤버 ID(상태 무관). 글을 올릴 때 태그 요청 알림을 보낼 때 쓴다.
    @Query("select t.taggedMember.id from ArticleTag t where t.article.id = :articleId")
    List<Long> findAllTaggedMemberIdsByArticleId(@Param("articleId") Long articleId);

    // 이 사람이 이 글에 아직 열린 태그(대기·수락)로 남아 있는가. 태그된 사람이 수락하려면 글을 열 수 있어야 한다.
    @Query("select count(t) > 0 from ArticleTag t where t.article.id = :articleId and t.taggedMember.id = :memberId"
            + " and t.status in (com.example.timetoeat.domain.article.entity.TagStatus.PENDING,"
            + " com.example.timetoeat.domain.article.entity.TagStatus.ACCEPTED)")
    boolean isOpenlyTagged(@Param("articleId") Long articleId, @Param("memberId") Long memberId);

    // 특정 게시글의 모든 태그를 한 번에 삭제
    void deleteByArticle_Id(Long articleId);

    // 여러 게시글의 수락된 태그를 (articleId, taggedMemberId) 쌍 목록으로 조회
    @Query("select t.article.id, t.taggedMember.id from ArticleTag t where t.article.id in :articleIds and t.status = " + ACCEPTED)
    List<Object[]> findTaggedMemberIdsByArticleIds(Collection<Long> articleIds);

    // 수락된 태그 멤버 ID(AI 식사 기록 저장 대상)
    @Query("select t.taggedMember.id from ArticleTag t where t.article.id = :articleId and t.status = " + ACCEPTED)
    List<Long> findTaggedMemberIds(@Param("articleId") Long articleId);

    /** 수락·거절·해제 때 태그 행을 잠근다. 글 행을 먼저 잠근 뒤에 부른다(글 삭제·AI 저장과 같은 순서). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from ArticleTag t where t.id = :id")
    Optional<ArticleTag> findByIdForUpdate(@Param("id") Long id);

    @Query("select new com.example.timetoeat.domain.article.repository.TagRef("
            + "t.article.id, t.taggedMember.id, t.article.author.id) from ArticleTag t where t.id = :id")
    Optional<TagRef> findRefById(@Param("id") Long id);
}
