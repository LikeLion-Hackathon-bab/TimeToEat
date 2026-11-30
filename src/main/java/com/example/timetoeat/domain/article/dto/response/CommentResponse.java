package com.example.timetoeat.domain.article.dto.response;

import com.example.timetoeat.domain.article.entity.ArticleComment;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CommentResponse {

    private Long commentId;
    private Long authorId;
    private String authorUsername;
    private Long parentCommentId;
    private String content;
    private LocalDateTime createdAt;
    /** 고친 시각. 고친 적 없으면 null. */
    private LocalDateTime editedAt;
    /** 지운 댓글 자리. true 면 내용·글쓴이는 비어 있고 답글만 이어진다. */
    private boolean deleted;

    @Builder
    CommentResponse(Long commentId, Long authorId, String authorUsername,
                    Long parentCommentId, String content, LocalDateTime createdAt,
                    LocalDateTime editedAt, boolean deleted) {

        this.commentId = commentId;
        this.authorId = authorId;
        this.authorUsername = authorUsername;
        this.parentCommentId = parentCommentId;
        this.content = content;
        this.createdAt = createdAt;
        this.editedAt = editedAt;
        this.deleted = deleted;
    }

    public static CommentResponse from(ArticleComment comment) {
        return from(comment, comment.getParentComment() != null ? comment.getParentComment().getId() : null);
    }

    /** parentCommentId 를 직접 정한다. 목록은 어느 원댓글 아래에 그릴지를 준다. */
    public static CommentResponse from(ArticleComment comment, Long parentCommentId) {
        if (comment.isDeleted()) {
            // 지운 댓글은 누가 무엇을 썼는지 보이지 않는다. 답글을 이어 그릴 자리만 준다.
            return CommentResponse.builder()
                    .commentId(comment.getId())
                    .parentCommentId(parentCommentId)
                    .content("")
                    .createdAt(comment.getCreatedAt())
                    .deleted(true)
                    .build();
        }
        return CommentResponse.builder()
                .commentId(comment.getId())
                .authorId(comment.getAuthor().getId())
                .authorUsername(comment.getAuthor().getUsername())
                .parentCommentId(parentCommentId)
                .content(comment.getContent())
                .createdAt(comment.getCreatedAt())
                .editedAt(comment.getEditedAt())
                .build();
    }
}
