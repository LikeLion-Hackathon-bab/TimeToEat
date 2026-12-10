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
import com.example.timetoeat.domain.block.service.BlockQueryService;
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
    private final BlockQueryService blockQuery;
    private final ArticleAccess articleAccess;
    private final ArticleFeedHideRepository feedHideRepository;
    private final EntityManager entityManager;
    private final ApplicationEventPublisher applicationEventPublisher;
    private final ImageUrlPolicy imageUrlPolicy;
    private final MealSuggestionRepository mealSuggestionRepository;
    private final com.example.timetoeat.global.ratelimit.ActionLimiter actionLimiter;

    private final Clock clock;

    // 게시글 작성
    public Long createArticle(CreateArticleRequest req, Long authorId) {
        return createArticle(req, authorId, null);
    }

    /**
     * idempotencyKey 가 있으면 같은 글쓴이의 같은 키로는 글을 한 번만 만든다(#301).
     * 이미 만든 글이 있으면 그 id 를 돌려주고 태그·알림·음식 인식은 다시 하지 않는다.
     * 두 요청이 동시에 오면 늦은 쪽 INSERT 가 유일 키에 걸린다. 그 경우는 컨트롤러가 먼저 저장된 글을 찾아 돌려준다.
     */
    public Long createArticle(CreateArticleRequest req, Long authorId, String idempotencyKey) {
        if (idempotencyKey != null) {
            var existing = articleRepository.findIdByAuthorIdAndIdempotencyKey(authorId, idempotencyKey);
            if (existing.isPresent()) {
                return existing.get();
            }
        }
        validateImage(req.getImageUrl(), authorId);
        // 태그 대상은 실제 회원이어야 한다. 가짜 시연 친구(음수 id)나 없는 회원이면 FK 위반 500 대신 400.
        var ids = new HashSet<>(req.getTaggedMemberIds());
        ids.remove(authorId);
        if (ids.stream().anyMatch(id -> id == null || id <= 0)
                || (!ids.isEmpty() && memberRepository.countByIdIn(ids) != ids.size())) {
            throw new CustomException(GlobalErrorCode.BAD_REQUEST, "태그할 회원이 올바르지 않습니다.");
        }
        // 나만 보기 글은 태그된 친구도 볼 수 없다. 열 수 없는 글로 태그 알림을 보내지 않게 막는다(#347).
        if (!ids.isEmpty() && req.resolvedVisibility() == ArticleVisibility.PRIVATE) {
            throw new CustomException(ArticleErrorCode.TAG_NOT_ALLOWED_PRIVATE);
        }
        // 태그 후보 화면과 같은 출처(FriendDirectory). 친구가 아닌 회원을 태그해 알림·피드 노출을 만들지 못하게 한다
        if (!ids.isEmpty() && !new HashSet<>(friendDirectory.friendIdsOf(authorId)).containsAll(ids)) {
            throw new CustomException(ArticleErrorCode.TAG_NOT_FRIEND);
        }
        // 글마다 음식 인식 작업이 하나 생긴다. 회원마다 10분 10개·24시간 30개까지(429 ARTICLE_TOO_MANY).
        // 같은 키 재전송(위에서 돌려줌)과 잘못된 요청(위에서 400)은 세지 않는다. 아직 잠근 행이 없을 때 본다.
        actionLimiter.check(com.example.timetoeat.global.ratelimit.ActionType.ARTICLE_WRITE, authorId);

        MemberEntity authorRef = entityManager.getReference(MemberEntity.class, authorId);

        LocalDateTime nowKst = LocalDateTime.now(clock);

        // mealDate는 업로드 시각의 '날짜'로 고정
        var resolvedDate = nowKst.toLocalDate();
        // mealTime은 프론트가 보낸 HH:mm:ss를 그대로 사용(없으면 now 기준으로 폴백)
        var resolvedTime = (req.getMealTime() != null) ? req.getMealTime() : nowKst.toLocalTime();

        Article article = req.toEntity(authorRef, resolvedDate, resolvedTime, idempotencyKey);
        articleRepository.save(article);

        // 태그 저장 (자기 자신 제거 + 중복 제거, 위에서 검증)
        for (Long taggedId : ids) {
            MemberEntity taggedRef = entityManager.getReference(MemberEntity.class, taggedId);
            tagRepository.save(ArticleTag.of(taggedRef, article));
        }

        // 사진 인식 작업 상태(대기) 행을 글과 같이 만든다. 나중의 상태 기록·고르기가 이미 있는 행만 잠가
        // 새 글끼리 같은 간격 잠금을 잡지 않는다(MySQL REPEATABLE READ 교착 방지).
        mealSuggestionRepository.save(MealSuggestion.analyzing(article, MealAnalysisStatus.PENDING));

        Long id = article.getId();

        // 식사 시각은 지금을 넘지 않는다. 저녁 6시에 "야식"(20:00)을 골라 올리면 마지막 식사 시각이 미래가 되어
        // 식사 상태가 4시간보다 오래 유지됐다(#300). 글에 저장하는 끼니 시간(mealTime)은 고른 그대로 둔다.
        LocalDateTime mealAtKst = LocalDateTime.of(resolvedDate, resolvedTime);
        if (mealAtKst.isAfter(nowKst)) {
            mealAtKst = nowKst;
        }

        // 커밋 이후 처리할 이벤트 발행
        applicationEventPublisher.publishEvent(
                new com.example.timetoeat.domain.article.event.ArticleCreatedEvent(
                        id, authorId, article.getImageUrl(), mealAtKst
                )
        );

        return id;
    }

    /**
     * 글에 넣을 사진 주소를 검사한다. 글 작성과 글 고치기(ArticleEditService)가 같이 쓴다.
     */
    void validateImage(String imageUrl, Long authorId) {
        // 사진 주소는 다른 회원 화면에 그대로 뜨고 AI 가 내려받는다. 업로드 CDN(허용 호스트) https 주소만 저장한다.
        java.net.URI imageUri = imageUrlPolicy.parseAllowed(imageUrl);
        if (imageUri == null) {
            throw new CustomException(ArticleErrorCode.INVALID_IMAGE_URL);
        }
        // 업로드 주소는 articles/{회원번호}/... 모양이다. 다른 회원 번호가 든 주소로는 글을 만들지 못한다(#302).
        // 그 모양이 아닌 주소(예전 글, 시드 사진)는 허용 호스트만 본다.
        // 브라우저는 %2e·..·// 같은 경로를 서버와 다르게 풀어서 남의 사진을 가리킬 수 있다. 그런 주소는 받지 않는다.
        if (!isCanonicalPath(imageUri)) {
            throw new CustomException(ArticleErrorCode.INVALID_IMAGE_URL);
        }
        Long uploaderId = uploaderIdOf(imageUri);
        if (uploaderId != null && !uploaderId.equals(authorId)) {
            throw new CustomException(ArticleErrorCode.NOT_OWNED_IMAGE);
        }
    }

    /** 같은 키로 먼저 저장된 글의 id. 동시에 온 같은 요청이 유일 키에 걸린 뒤 컨트롤러가 부른다. */
    @Transactional(readOnly = true)
    public java.util.Optional<Long> findByIdempotencyKey(Long authorId, String idempotencyKey) {
        return articleRepository.findIdByAuthorIdAndIdempotencyKey(authorId, idempotencyKey);
    }

    // 경로 어디에 있든 articles/{숫자}/ 를 찾는다(버킷 이름 같은 앞 경로가 붙어도 놓치지 않게)
    private static final java.util.regex.Pattern UPLOAD_PATH = java.util.regex.Pattern.compile("(?:^|/)articles/(\\d{1,18})/");
    // 점·빗금·역빗금을 퍼센트로 감싼 것(%2e, %2f, %5c). 브라우저가 경로 구분으로 다시 풀 수 있다.
    private static final java.util.regex.Pattern ENCODED_SEPARATOR = java.util.regex.Pattern.compile("(?i)%(2e|2f|5c)");

    /** 경로가 그대로 읽히는 모양인지. ., .. 조각, 빈 조각(//), 역빗금, 감싼 점·빗금이 있으면 false. */
    static boolean isCanonicalPath(java.net.URI imageUri) {
        String raw = imageUri.getRawPath();
        if (raw == null || raw.isEmpty()) return true;
        if (raw.contains("\\") || raw.contains("//") || ENCODED_SEPARATOR.matcher(raw).find()) return false;
        for (String segment : raw.split("/", -1)) {
            if (segment.equals(".") || segment.equals("..")) return false;
        }
        return true;
    }

    /**
     * 업로드 주소(articles/{회원번호}/...)면 그 회원 번호, 아니면 null. isCanonicalPath 를 통과한 주소에만 쓴다.
     * 저장소는 %61 같은 글자를 풀어서 파일을 찾으므로 회원 번호는 푼 경로에서 본다.
     * %2e·%2f·%5c 는 앞에서 막았으니 풀어도 / 나 . 이 새로 생기지 않는다.
     */
    static Long uploaderIdOf(java.net.URI imageUri) {
        String path = imageUri.getPath();
        if (path == null) return null;
        var m = UPLOAD_PATH.matcher(path);
        return m.find() ? Long.valueOf(m.group(1)) : null;
    }

    // 공개 범위 바꾸기 (글쓴이만). 볼 수 없는 글(숨긴 글 포함)은 404, 보이지만 남의 글이면 403.
    public void changeVisibility(Long articleId, Long requesterId, ArticleVisibility visibility) {
        Article article = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        articleAccess.requireAuthor(requesterId, article);
        if (article.getVisibility() == visibility) return;
        // 이미 단 태그는 남긴다. 태그된 친구의 식사 기록이 이 태그에 기대기 때문이다. 나만 보기면 그 친구도 글을 못 본다.
        articleRepository.updateVisibility(articleId, requesterId, visibility);
    }

    // 내 홈 피드에서 숨기기. 볼 수 있는 남의 글만. 여러 번 보내도 결과가 같고, 글쓴이에게 알리지 않는다.
    public void hideFromMyFeed(Long articleId, Long memberId) {
        Article article = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        articleAccess.requireView(memberId, article);
        if (article.isAuthoredBy(memberId)) throw new CustomException(ArticleErrorCode.CANNOT_HIDE_OWN_ARTICLE);
        feedHideRepository.insertIfAbsent(memberId, articleId, LocalDateTime.now(clock));
    }

    // 숨기기 취소. 숨긴 적 없거나 이제 볼 수 없는 글이어도 204(내 숨김 행만 지운다).
    public void unhideFromMyFeed(Long articleId, Long memberId) {
        feedHideRepository.deleteByMemberAndArticle(memberId, articleId);
    }

    // 게시글 삭제 (작성자만)
    public void deleteArticle(Long articleId, Long requesterId) {
        int deleted = articleRepository.deleteByIdAndAuthorId(articleId, requesterId);
        if (deleted > 0) return;  // 바로 성공

        // 아무 것도 안 지워졌으면 이유 판별. 볼 수 없는 글(숨긴 글 포함)은 없는 글과 같은 404, 보이는 남의 글은 403
        Article article = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        articleAccess.requireAuthor(requesterId, article);
        throw new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND); // 그사이 다른 요청이 먼저 지웠다
    }

    // '좋아요' 토글
    public ArticleLikeToggleResponse toggleLike(Long articleId, Long memberId) {
        Article article = lockForReaction(articleId, memberId);
        rejectIfBlocked(article.getAuthor().getId(), memberId);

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
        Article article = lockForReaction(articleId, memberId);
        rejectIfBlocked(article.getAuthor().getId(), memberId);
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
        return addComment(articleId, memberId, req, null);
    }

    /**
     * idempotencyKey 가 있으면 같은 사람의 같은 키로는 댓글을 한 번만 만든다.
     * 이미 만든 댓글이 같은 글·같은 부모면 그 id 를 돌려주고 개수·알림은 다시 하지 않는다. 다른 글·부모면 422.
     * 두 요청이 동시에 오면 글 행 잠금으로 줄을 선다. 다만 늦은 쪽은 잠금 전에 글을 읽어(lockForReaction 의 첫 조회)
     * 그때의 스냅숏으로 키를 찾으므로 앞 댓글을 못 본다. 그 경우 INSERT 가 유일 키에 걸리고 컨트롤러가 다시 찾아 돌려준다.
     */
    public Long addComment(Long articleId, Long memberId, CreateCommentRequest req, String idempotencyKey) {
        Article article = lockForReaction(articleId, memberId);
        rejectIfBlocked(article.getAuthor().getId(), memberId);
        if (idempotencyKey != null) {
            var replay = findCommentReplay(memberId, idempotencyKey, articleId, req.getParentCommentId());
            if (replay.isPresent()) return replay.get();
        }
        MemberEntity authorRef = entityManager.getReference(MemberEntity.class, memberId);

        ArticleComment replied = null; // 사용자가 답글을 단 글
        ArticleComment parent = null;  // 저장할 부모(항상 원댓글)
        if (req.getParentCommentId() != null) {
            replied = commentRepository.findById(req.getParentCommentId())
                    .orElseThrow(() -> new CustomException(ArticleErrorCode.PARENT_COMMENT_NOT_FOUND));
            if (replied.isHidden()) throw new CustomException(ArticleErrorCode.PARENT_COMMENT_NOT_FOUND);
            rejectIfBlocked(replied.getAuthor().getId(), memberId);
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
            if (parent != replied) { // 숨긴 원댓글이나 차단한 회원의 원댓글 아래에도 못 단다
                if (parent.isHidden()) throw new CustomException(ArticleErrorCode.PARENT_COMMENT_NOT_FOUND);
                rejectIfBlocked(parent.getAuthor().getId(), memberId);
            }
        }

        ArticleComment saved = commentRepository.save(
                req.toEntity(authorRef, article, parent, idempotencyKey)
        );
        articleRepository.increaseCommentCount(article.getId());
        applicationEventPublisher.publishEvent(new com.example.timetoeat.domain.notification.event.NotificationEvents.CommentCreated( // F25: 커밋 뒤 알림
                article.getId(), article.getAuthor().getId(), saved.getId(), memberId,
                replied == null ? null : replied.getId(), replyNoticeTarget(replied, article),
                req.getContent()));
        return saved.getId();
    }

    /**
     * 같은 사람이 같은 키로 이미 만든 댓글의 id. 없으면 빈 값.
     * 그 댓글이 다른 글이나 다른 부모에 달렸으면 키를 다른 요청에 다시 쓴 것이라 422.
     * 내용(content)은 비교하지 않는다. 그사이 댓글을 고쳤을 수 있다.
     */
    public java.util.Optional<Long> findCommentReplay(Long memberId, String idempotencyKey, Long articleId, Long parentCommentId) {
        return commentRepository.findByAuthorIdAndIdempotencyKey(memberId, idempotencyKey).map(existing -> {
            if (!existing.getArticle().getId().equals(articleId) || !sameParent(existing, parentCommentId)) {
                throw new CustomException(ArticleErrorCode.COMMENT_IDEMPOTENCY_KEY_REUSED);
            }
            return existing.getId();
        });
    }

    // 저장한 부모는 항상 원댓글이다. 요청이 답글에 단 답글이면 그 원댓글과 비교한다.
    private boolean sameParent(ArticleComment existing, Long requestedParentId) {
        ArticleComment saved = existing.getParentComment();
        if (requestedParentId == null || saved == null) return requestedParentId == null && saved == null;
        if (saved.getId().equals(requestedParentId)) return true;
        return commentRepository.findById(requestedParentId)
                .map(c -> rootOf(c).getId().equals(saved.getId()))
                .orElse(false);
    }

    // 댓글 고치기 (댓글 쓴 사람만). 개수·알림은 바뀌지 않는다.
    public CommentResponse updateComment(Long articleId, Long commentId, Long requesterId, UpdateCommentRequest req) {
        // 글을 볼 수 없으면(친구를 끊었거나 나만 보기로 바뀐 글) 내 댓글이어도 고칠 수 없다. 글이 없을 때와 같은 404.
        // 관리자가 숨긴 글이면 글쓴이도 ARTICLE_HIDDEN(404). 숨긴 뒤 댓글 내용이 바뀌지 않게 한다.
        lockForReaction(articleId, requesterId);
        // 글 행 → 댓글 행 순서로 잠근다(댓글 쓰기·삭제와 같은 순서라 교착이 없다).
        ArticleComment comment = commentRepository.findByIdForUpdate(commentId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.COMMENT_NOT_FOUND));
        // 관리자가 숨긴 댓글은 없는 것처럼 404. 숨긴 뒤 내용을 바꿔 복구 판단을 흐리지 못하게 한다
        if (!comment.getArticle().getId().equals(articleId) || comment.isDeleted() || comment.isHidden()) {
            throw new CustomException(ArticleErrorCode.COMMENT_NOT_FOUND);
        }
        if (!comment.isWrittenBy(requesterId)) throw new CustomException(ArticleErrorCode.NO_PERMISSION);

        comment.edit(req.getContent(), LocalDateTime.now(clock));
        ArticleComment parent = comment.getParentComment();
        return CommentResponse.from(comment, parent == null ? null : rootOf(parent).getId());
    }

    // 답글 알림을 받을 사람. 그 사람이 이 글을 볼 수 없으면(나만 보기로 바뀐 글, 끊은 친구) 보내지 않는다.
    // 알림에 답글 내용이 들어가므로 볼 수 없는 글의 내용이 알림으로 새지 않게 한다.
    private Long replyNoticeTarget(ArticleComment replied, Article article) {
        if (replied == null || replied.getAuthor() == null) return null;
        Long target = replied.getAuthor().getId();
        return articleAccess.canView(target, article) ? target : null;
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
        // 숨긴 글의 댓글은 글쓴이만 지운다. 다른 회원에게는 글을 지웠을 때(댓글도 같이 지워짐)와 같은 404(#633)
        if (articleAccess.isHiddenFrom(requesterId, comment.getArticle())) {
            throw new CustomException(ArticleErrorCode.COMMENT_NOT_FOUND);
        }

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

    /**
     * 좋아요·댓글 쓰기·댓글 고치기가 쓰는 글 행 잠금. 잠그기 전에 볼 수 있는지 보고(볼 수 없는 회원이 잠금을 잡고
     * 기다리지 않게), 잠근 뒤 숨김을 다시 본다. 먼저 읽은 글은 떼어 내서 잠금 읽기가 최신 숨김 값을 가져오게 한다.
     */
    private Article lockForReaction(Long articleId, Long memberId) {
        Article peek = articleRepository.findById(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        articleAccess.requireCanReact(memberId, peek);
        entityManager.detach(peek);
        Article article = articleRepository.findByIdForUpdate(articleId)
                .orElseThrow(() -> new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND));
        articleAccess.requireNotHiddenAfterLock(memberId, article);
        return article;
    }

    /** 차단 관계(어느 쪽이든)인 사람의 글·댓글에는 좋아요·댓글을 달 수 없다. 글이 없는 것처럼 404로 답한다. */
    private void rejectIfBlocked(Long ownerId, Long memberId) {
        if (blockQuery.isBlockedEitherWay(ownerId, memberId)) {
            throw new CustomException(ArticleErrorCode.ARTICLE_NOT_FOUND);
        }
    }
}
