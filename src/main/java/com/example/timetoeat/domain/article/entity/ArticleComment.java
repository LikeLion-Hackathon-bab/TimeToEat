package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;
import java.util.Objects;


@Getter
@Entity
@Table(name = "article_comment",
        indexes = {
                @Index(name = "idx_comment_article", columnList = "article_id"),
                @Index(name = "idx_comment_parent",  columnList = "parent_id")
        },
        // 같은 사람의 같은 작성 요청(Idempotency-Key)은 한 번만 저장한다. 키가 없는 댓글(NULL)은 여러 건이어도 된다.
        uniqueConstraints = @UniqueConstraint(name = "uk_comment_author_idempotency_key",
                columnNames = {"author_id", "idempotency_key"}))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ArticleComment extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    private MemberEntity author;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "article_id", nullable = false)
    @org.hibernate.annotations.OnDelete(action = org.hibernate.annotations.OnDeleteAction.CASCADE)
    private Article article;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    @org.hibernate.annotations.OnDelete(action = org.hibernate.annotations.OnDeleteAction.CASCADE)
    private ArticleComment parentComment;  // 대댓글

    @Column(nullable = false, length = 500)
    private String content;

    /** 관리자가 숨긴 시각. 숨긴 댓글과 그 답글은 댓글 목록에서 빠진다(TimeToEat#334). */
    @Column(name = "hidden_at")
    private java.time.LocalDateTime hiddenAt;

    /** 마지막으로 고친 시각. 고친 적 없으면 NULL. */
    @Column(name = "edited_at")
    private LocalDateTime editedAt;

    /** 답글이 달린 댓글을 지운 시각. 자리만 남기고 내용은 비운다. NULL = 살아 있음. */
    @Column(name = "deleted_at")
    private LocalDateTime deletedAt;

    /** 작성 요청의 Idempotency-Key. 응답을 못 받은 앱이 다시 보내도 댓글이 하나만 생기게 한다. 없으면 NULL. */
    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    @Builder
    private ArticleComment(MemberEntity author, Article article, ArticleComment parentComment, String content,
                           String idempotencyKey) {
        this.author = Objects.requireNonNull(author, "author must not be null");
        this.article = Objects.requireNonNull(article, "article must not be null");
        this.parentComment = parentComment;
        this.content = Objects.requireNonNull(content, "content must not be null");
        this.idempotencyKey = idempotencyKey; // 선택값
    }

    // 본인 댓글인지
    public boolean isWrittenBy(Long memberId) {
        return author != null && author.getId().equals(memberId);
    }

    public boolean isHidden() { return hiddenAt != null; }

    /** 관리자 숨김·복구. */
    public void setHidden(boolean hidden, java.time.LocalDateTime now) { this.hiddenAt = hidden ? now : null; }

    public boolean isDeleted() {
        return deletedAt != null;
    }

    /** 내용을 고친다. 같은 내용이면 아무것도 바꾸지 않는다. 바꿨으면 true. */
    public boolean edit(String newContent, LocalDateTime now) {
        Objects.requireNonNull(newContent, "content must not be null");
        if (newContent.equals(this.content)) return false;
        this.content = newContent;
        this.editedAt = now;
        return true;
    }

    /** 답글이 있어 행을 지울 수 없을 때 자리만 남긴다. 지운 글 내용은 남기지 않는다. */
    public void markDeleted(LocalDateTime now) {
        this.content = "";
        this.deletedAt = now;
    }
}
