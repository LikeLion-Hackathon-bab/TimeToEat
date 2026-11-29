package com.example.timetoeat.domain.article.service;

import com.example.timetoeat.domain.article.dto.request.CreateArticleRequest;
import com.example.timetoeat.domain.article.dto.request.CreateCommentRequest;
import com.example.timetoeat.domain.article.dto.request.UpdateCommentRequest;
import com.example.timetoeat.domain.article.dto.response.CommentResponse;
import com.example.timetoeat.domain.article.dto.response.ArticleLikeToggleResponse;
import com.example.timetoeat.domain.article.entity.*;
import com.example.timetoeat.domain.article.exception.ArticleErrorCode;
import com.example.timetoeat.domain.article.repository.*;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.global.error.GlobalErrorCode;

import com.example.timetoeat.global.error.exception.CustomException;
import com.example.timetoeat.global.image.ImageUrlPolicy;
import jakarta.persistence.EntityManager;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashSet;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class ArticleCommandService {

    private final ArticleRepository articleRepository;
    private final ArticleLikeRepository likeRepository;
    private final ArticleCommentRepository commentRepository;
    private final ArticleTagRepository tagRepository;
    private final MemberJpaRepository memberRepository;
    private final FriendDirectory friendDirectory;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final ImageUrlPolicy imageUrlPolicy;

    private final Clock clock;

    // 게시글 작성
    public Long createArticle(CreateArticleRequest req, Long authorId) {
        // 사진 주소는 다른 회원 화면에 그대로 뜨고 AI 가 내려받는다. 업로드 CDN(허용 호스트) https 주소만 저장한다.
        if (!imageUrlPolicy.isAllowed(req.getImageUrl())) {
            throw new CustomException(ArticleErrorCode.INVALID_IMAGE_URL);
        }
        // 태그 대상은 실제 회원이어야 한다. 가짜 시연 친구(음수 id)나 없는 회원이면 FK 위반 500 대신 400.
        var ids = new HashSet<>(req.getTaggedMemberIds());
        ids.remove(authorId);
        if (ids.stream().anyMatch(id -> id == null || id <= 0)
                || (!ids.isEmpty() && memberRepository.countByIdIn(ids) != ids.size())) {
            throw new CustomException(GlobalErrorCode.BAD_REQUEST, "태그할 회원이 올바르지 않습니다.");
        }
        // 태그 후보 화면과 같은 출처(FriendDirectory). 친구가 아닌 회원을 태그해 알림·피드 노출을 만들지 못하게 한다
        if (!ids.isEmpty() && !new HashSet<>(friendDirectory.friendIdsOf(authorId)).containsAll(ids)) {
            throw new CustomException(ArticleErrorCode.TAG_NOT_FRIEND);
        }

        MemberEntity authorRef = entityManager.getReference(MemberEntity.class, authorId);

        LocalDateTime nowKst = LocalDateTime.now(clock);

        // mealDate는 업로드 시각의 '날짜'로 고정
        var resolvedDate = nowKst.toLocalDate();
        // mealTime은 프론트가 보낸 HH:mm:ss를 그대로 사용(없으면 now 기준으로 폴백)
        var resolvedTime = (req.getMealTime() != null) ? req.getMealTime() : nowKst.toLocalTime();

        Article article = req.toEntity(authorRef, resolvedDate, resolvedTime);
        articleRepository.save(article);

        // 태그 저장 (자기 자신 제거 + 중복 제거, 위에서 검증)
        for (Long taggedId : ids) {
            MemberEntity taggedRef = entityManager.getReference(MemberEntity.class, taggedId);
            tagRepository.save(ArticleTag.of(taggedRef, article));
        }

        Long id = article.getId();

        LocalDateTime mealAtKst = LocalDateTime.of(resolvedDate, resolvedTime);

        // 커밋 이후 처리할 이벤트 발행
        applicationEventPublisher.publishEvent(
                new com.example.timetoeat.domain.article.event.ArticleCreatedEvent(
                        id, authorId, article.getImageUrl(), mealAtKst
                )
        );

        return id;
    }

    // 게시글 삭제 (작성자만)
    public void deleteArticle(Long articleId, Long requesterId) {
        int deleted = articleRepository.deleteByIdAndAuthorId(articleId, requesterId);
        if (deleted > 0) return;  // 바로 성공

        // 아무 것도 안 지워졌으면 이유 판별(403 / 404)
        if (articleRepository.existsById(articleId)) {
            throw new CustomException(ArticleErrorCode.NO_PERMISSION);
        }
        throw new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND);
    }

    // '좋아요' 토글
    public ArticleLikeToggleResponse toggleLike(Long articleId, Long memberId) {
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));

        Long authorId = article.getAuthor().getId();
        // 개수는 원자 UPDATE, 좋아요 행은 insert ignore / 조건 delete 로 바꾼다(TX-2·TX-3).
        // 예외를 잡아서 넘기는 방식은 트랜잭션이 rollback-only 가 되어 커밋에서 500 이 났다.
        var existing = likeRepository.findByArticle_IdAndMember_Id(articleId, memberId);
        if (existing.isPresent()) {
            // 이미 '좋아요' -> 취소
            if (likeRepository.deleteLike(articleId, memberId) == 1) {
                articleRepository.decreaseLikeCount(articleId);
            }
            return ArticleLikeToggleResponse.of(false, currentLikeCount(articleId));
        }
        if (likeRepository.insertIfAbsent(articleId, memberId) == 1) {
            articleRepository.increaseLikeCount(articleId);
            applicationEventPublisher.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.PostLiked(
                    articleId, authorId, memberId)); // F25: 커밋 뒤 알림
        }
        // 0 이면 같은 회원의 다른 요청이 먼저 눌렀다(더블탭). 결과는 같으니 그대로 '좋아요' 상태로 답한다.
        return ArticleLikeToggleResponse.of(true, currentLikeCount(articleId));
    }

    /**
     * '좋아요' 상태를 정한다(PUT=true, DELETE=false). 같은 요청을 몇 번 보내도 결과가 같다.
     * 토글과 같이 글 행을 먼저 잠가서 같은 글의 좋아요 요청끼리 차례로 처리한다(MySQL 교착 방지).
     */
    public ArticleLikeToggleResponse setLike(Long articleId, Long memberId, boolean like) {
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        Long authorId = article.getAuthor().getId();
        boolean present = likeRepository.existsByArticle_IdAndMember_Id(articleId, memberId);
        if (like && !present) {
            if (likeRepository.insertIfAbsent(articleId, memberId) == 1) {
                articleRepository.increaseLikeCount(articleId);
                applicationEventPublisher.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.PostLiked(
                        articleId, authorId, memberId)); // F25: 커밋 뒤 알림
            }
        } else if (!like && present) {
            if (likeRepository.deleteLike(articleId, memberId) == 1) {
                articleRepository.decreaseLikeCount(articleId);
            }
        }
        return ArticleLikeToggleResponse.of(like, currentLikeCount(articleId));
    }

    private int currentLikeCount(Long articleId) {
        return articleRepository.findLikeCount(articleId).orElse(0);
    }

    // 댓글/대댓글 작성
    public Long addComment(Long articleId, Long memberId, CreateCommentRequest req) {
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        MemberEntity authorRef = entityManager.getReference(MemberEntity.class, memberId);

        ArticleComment replied = null; // 사용자가 답글을 단 글
        ArticleComment parent = null;  // 저장할 부모(항상 원댓글)
        if (req.getParentCommentId() != null) {
            replied = commentRepository.findById(req.getParentCommentId())
                    .orElseThrow(() -> new CustomException(ArticleErrorCode.PARENT_COMMENT_NOT_FOUND));
            // 부모 댓글이 같은 글인지 확인
            if (!replied.getArticle().getId().equals(article.getId())) {
                throw new CustomException(ArticleErrorCode.PARENT_COMMENT_NOT_IN_ARTICLE);
            }
            // 지운 댓글 자리에는 답글을 달 수 없다. 같은 묶음의 다른 답글에는 달 수 있다.
            if (replied.isDeleted()) {
                throw new CustomException(ArticleErrorCode.PARENT_COMMENT_NOT_FOUND);
            }
            // 목록은 원댓글과 그 아래 답글만 그린다. 답글에 단 답글도 원댓글 아래에 둔다.
            parent = replied;
            for (int hop = 0; parent.getParentComment() != null && hop < 100; hop++) parent = parent.getParentComment();
        }

        ArticleComment saved = commentRepository.save(
                req.toEntity(authorRef, article, parent)
        );
        articleRepository.increaseCommentCount(article.getId());
        applicationEventPublisher.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.CommentCreated( // F25: 커밋 뒤 알림
                article.getId(), article.getAuthor().getId(), saved.getId(), memberId,
                replied == null ? null : replied.getId(), replied == null ? null : replied.getAuthor().getId(),
                req.getContent()));
        return saved.getId();
    }

    // 댓글 고치기 (댓글 쓴 사람만). 개수·알림은 바뀌지 않는다.
    public CommentResponse updateComment(Long articleId, Long commentId, Long requesterId, UpdateCommentRequest req) {
        // 이 댓글 행만 잠근다. 삭제는 글 행 → 댓글 행 순서로 잠그므로 서로 기다리기만 하고 교착은 없다.
        ArticleComment comment = commentRepository.findByIdForUpdate(commentId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.COMMENT_NOT_FOUND));
        if (!comment.getArticle().getId().equals(articleId) || comment.isDeleted()) {
            throw new CustomException(ArticleErrorCode.COMMENT_NOT_FOUND);
        }
        if (!comment.isWrittenBy(requesterId)) throw new CustomException(ArticleErrorCode.NO_PERMISSION);

        comment.edit(req.getContent(), LocalDateTime.now(clock));
        ArticleComment parent = comment.getParentComment();
        return CommentResponse.from(comment, parent == null ? null : rootOf(parent).getId());
    }

    // 댓글 삭제 (글 소유자: 모든 댓글 / 댓글 작성자: 본인 댓글만)
    public void deleteComment(Long commentId, Long requesterId) {
        // 글 id만 먼저 알아내고, 댓글 작성과 같은 순서로 글 행을 잠근 뒤에 댓글·답글을 다시 본다.
        // 잠금 전에 답글 수를 세면 잠금을 기다리는 사이 달린 답글을 빼먹는다.
        Long articleId = commentRepository.findArticleIdById(commentId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.COMMENT_NOT_FOUND));
        articleRepository.findByIdForUpdate(articleId);
        // 잠금 읽기라 최신 커밋을 본다. 다른 사람이 먼저 지웠으면 404.
        ArticleComment comment = commentRepository.findByIdForUpdate(commentId)
                .filter(c -> !c.isDeleted())
                .orElseThrow(() -> new CustomException(ArticleErrorCode.COMMENT_NOT_FOUND));

        boolean isArticleOwner = comment.getArticle().isAuthoredBy(requesterId);
        boolean isCommentAuthor = comment.isWrittenBy(requesterId);
        if (!isArticleOwner && !isCommentAuthor) throw new CustomException(ArticleErrorCode.NO_PERMISSION);

        if (commentRepository.countChildrenForUpdate(commentId) > 0) {
            // 아래에 다른 사람 답글이 있으면 행을 지우지 않고 자리만 남긴다(DB 규칙상 행을 지우면 답글도 같이 지워짐).
            comment.markDeleted(LocalDateTime.now(clock));
            commentRepository.flush();
        } else {
            ArticleComment parent = comment.getParentComment();
            commentRepository.delete(comment);
            commentRepository.flush();
            // 자리만 남은 위 댓글에 답글이 더 없으면 그 자리도 지운다.
            for (int hop = 0; parent != null && hop < 100; hop++) {
                ArticleComment p = commentRepository.findByIdForUpdate(parent.getId()).orElse(null);
                if (p == null || !p.isDeleted() || commentRepository.countChildrenForUpdate(p.getId()) > 0) break;
                parent = p.getParentComment();
                commentRepository.delete(p);
                commentRepository.flush();
            }
        }
        articleRepository.syncCommentCount(articleId);
    }

    private static ArticleComment rootOf(ArticleComment c) {
        ArticleComment root = c;
        for (int hop = 0; root.getParentComment() != null && hop < 100; hop++) root = root.getParentComment();
        return root;
    }
}
