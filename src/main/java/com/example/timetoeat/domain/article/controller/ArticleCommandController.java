package com.example.timetoeat.domain.article.controller;

import com.example.timetoeat.domain.article.dto.request.ChangeVisibilityRequest;
import com.example.timetoeat.domain.article.dto.request.CreateArticleRequest;
import com.example.timetoeat.domain.article.dto.request.CreateCommentRequest;
import com.example.timetoeat.domain.article.dto.request.UpdateArticleRequest;
import com.example.timetoeat.domain.article.dto.response.ArticleEditResponse;
import com.example.timetoeat.domain.article.dto.request.UpdateCommentRequest;
import com.example.timetoeat.domain.article.dto.response.CommentResponse;
import com.example.timetoeat.domain.article.dto.response.ArticleLikeToggleResponse;
import com.example.timetoeat.domain.article.service.ArticleCommandService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import com.example.timetoeat.global.auth.LoginMemberId;
import com.example.timetoeat.global.ratelimit.ActionLimiter;
import com.example.timetoeat.global.ratelimit.ActionType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.UriComponentsBuilder;

@Validated
@RestController
@RequestMapping("/api/v1/articles")
@RequiredArgsConstructor
@PreAuthorize("isAuthenticated()")
public class ArticleCommandController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final ArticleCommandService articleCommandService;
    private final com.example.timetoeat.domain.article.service.ArticleEditService articleEditService;
    private final ActionLimiter actionLimiter;

    // 게시글 업로드
    @PostMapping
    public ResponseEntity<Void> createArticle(
            @Valid @RequestBody CreateArticleRequest createArticleRequest,
            @LoginMemberId Long meId,
            // 선택. 앱이 작성 한 번마다 만든 값. 응답을 못 받아 다시 보낼 때 같은 값을 보내면 글이 하나만 생긴다.
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false)
            @Pattern(regexp = CreateArticleRequest.IDEMPOTENCY_KEY_PATTERN, message = "Idempotency-Key 형식이 올바르지 않습니다.")
            String headerKey,
            UriComponentsBuilder uriComponentsBuilder) {

        String idempotencyKey = (headerKey != null) ? headerKey : createArticleRequest.getIdempotencyKey();
        Long id;
        try {
            id = articleCommandService.createArticle(createArticleRequest, meId, idempotencyKey);
        } catch (DataIntegrityViolationException e) {
            // 같은 키의 요청이 동시에 와서 늦은 쪽이 유일 키에 걸렸다. 먼저 저장된 글을 돌려준다.
            // 다른 제약 위반이면 같은 키의 글이 없으므로 그대로 던진다.
            if (idempotencyKey == null) throw e;
            id = articleCommandService.findByIdempotencyKey(meId, idempotencyKey).orElseThrow(() -> e);
        }

        return ResponseEntity.created(uriComponentsBuilder.path("/api/v1/articles/{id}").buildAndExpand(id).toUri()).build();
    }

    // 게시글 고치기 (작성자만, #423). 고친 뒤 모습을 통째로 보낸다. version 이 다르면 409.
    @PutMapping("/{articleId}")
    public ArticleEditResponse editArticle(
            @PathVariable @Positive Long articleId,
            @Valid @RequestBody UpdateArticleRequest request,
            @LoginMemberId Long meId
    ) {
        try {
            return articleEditService.edit(articleId, meId, request);
        } catch (org.springframework.dao.DataIntegrityViolationException
                 | org.springframework.dao.PessimisticLockingFailureException firstRowRace) {
            // 예전 글(후보 행 없음)의 사진을 바꾸다 인식 작업과 첫 행을 동시에 넣었다. MySQL 에서는 유일 키 위반보다
            // 교착(CannotAcquireLockException)이 더 흔하다. 이제 행이 있으니 한 번 더 한다.
            return articleEditService.edit(articleId, meId, request);
        }
    }

    // 공개 범위 바꾸기 (글쓴이만). FRIENDS = 친구 공개, PRIVATE = 나만 보기
    @PatchMapping("/{articleId}/visibility")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changeVisibility(
            @PathVariable @Positive Long articleId,
            @Valid @RequestBody ChangeVisibilityRequest changeVisibilityRequest,
            @LoginMemberId Long meId
    ) {
        articleCommandService.changeVisibility(articleId, meId, changeVisibilityRequest.getVisibility());
    }

    // 내 홈 피드에서 숨기기 / 되돌리기
    @PostMapping("/{articleId}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hide(
            @PathVariable @Positive Long articleId,
            @LoginMemberId Long meId
    ) {
        articleCommandService.hideFromMyFeed(articleId, meId);
    }

    @DeleteMapping("/{articleId}/hide")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unhide(
            @PathVariable @Positive Long articleId,
            @LoginMemberId Long meId
    ) {
        articleCommandService.unhideFromMyFeed(articleId, meId);
    }

    // 게시글 삭제 (작성자만)
    @DeleteMapping("/{articleId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteArticle(
            @PathVariable @Positive Long articleId,
            @LoginMemberId Long meId
    ) {

        articleCommandService.deleteArticle(articleId, meId);
    }

    // '좋아요' 하기. 여러 번 보내도 결과가 같다(더블탭·재시도에도 '좋아요' 상태 유지).
    @PutMapping("/{articleId}/like")
    public ArticleLikeToggleResponse like(
            @PathVariable @Positive Long articleId,
            @LoginMemberId Long meId
    ) {
        return articleCommandService.setLike(articleId, meId, true);
    }

    // '좋아요' 취소. 여러 번 보내도 결과가 같다.
    @DeleteMapping("/{articleId}/like")
    public ArticleLikeToggleResponse unlike(
            @PathVariable @Positive Long articleId,
            @LoginMemberId Long meId
    ) {
        return articleCommandService.setLike(articleId, meId, false);
    }

    // '좋아요' 토글(예전 클라이언트용). 빠르게 두 번 누르면 좋아요→취소가 되므로 새 화면은 PUT/DELETE 를 쓴다.
    @PostMapping("/{articleId}/like")
    public ArticleLikeToggleResponse toggleLike(
            @PathVariable @Positive Long articleId,
            @LoginMemberId Long meId
    ) {

        return articleCommandService.toggleLike(articleId, meId);
    }

    // 댓글 / 댓글 작성
    @PostMapping("/{articleId}/comments")
    public ResponseEntity<Long> addComment(
            @PathVariable @Positive Long articleId,
            @Valid @RequestBody CreateCommentRequest createCommentRequest,
            @LoginMemberId Long meId,
            // 선택. 글쓰기와 같은 형식. 응답을 못 받아 다시 보낼 때 같은 값을 보내면 댓글이 하나만 생긴다.
            @RequestHeader(value = IDEMPOTENCY_KEY, required = false)
            @Pattern(regexp = CreateArticleRequest.IDEMPOTENCY_KEY_PATTERN, message = "Idempotency-Key 형식이 올바르지 않습니다.")
            String idempotencyKey
    ) {

        // 같은 키로 다시 보낸 요청은 횟수를 세지 않고 처음 댓글을 돌려준다(다른 글·부모면 422)
        if (idempotencyKey != null) {
            var replay = articleCommandService.findCommentReplay(meId, idempotencyKey, articleId,
                    createCommentRequest.getParentCommentId());
            if (replay.isPresent()) return ResponseEntity.status(HttpStatus.CREATED).body(replay.get());
        }
        // 댓글마다 글쓴이에게 알림이 간다. 회원마다 1분 20개·24시간 300개까지(429 COMMENT_TOO_MANY)
        actionLimiter.check(ActionType.COMMENT, meId);
        Long id;
        try {
            id = articleCommandService.addComment(articleId, meId, createCommentRequest, idempotencyKey);
        } catch (DataIntegrityViolationException e) {
            // 같은 키의 요청이 동시에 와서 늦은 쪽이 유일 키에 걸렸다. 먼저 저장된 댓글을 돌려준다(다른 글·부모면 422).
            if (idempotencyKey == null) throw e;
            id = articleCommandService.findCommentReplay(meId, idempotencyKey, articleId,
                    createCommentRequest.getParentCommentId()).orElseThrow(() -> e);
        }

        return ResponseEntity.status(HttpStatus.CREATED).body(id);
    }

    // 댓글 고치기 (댓글 쓴 사람만)
    @PatchMapping("/{articleId}/comments/{commentId}")
    public CommentResponse updateComment(
            @PathVariable @Positive Long articleId,
            @PathVariable @Positive Long commentId,
            @Valid @RequestBody UpdateCommentRequest updateCommentRequest,
            @LoginMemberId Long meId
    ) {
        return articleCommandService.updateComment(articleId, commentId, meId, updateCommentRequest);
    }

    // 댓글 삭제 (글 소유자: 모든 댓글 가능, 댓글 작성자: 본인 댓글만 가능)
    @DeleteMapping("/comments/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteComment(
            @PathVariable @Positive Long commentId,
            @LoginMemberId Long meId
    ) {
        articleCommandService.deleteComment(commentId, meId);
    }
}
