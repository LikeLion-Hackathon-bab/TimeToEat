package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

@Getter
@Entity
@Table(name = "article_tag",
        uniqueConstraints = @UniqueConstraint(name = "uk_article_tag_article_member",
                columnNames = {"article_id", "tagged_member_id"}))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ArticleTag {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "tagged_member_id", nullable = false)
    private MemberEntity taggedMember;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "article_id", nullable = false)
    @org.hibernate.annotations.OnDelete(action = org.hibernate.annotations.OnDeleteAction.CASCADE)
    private Article article;

    /**
     * 태그 상태. 새 태그는 PENDING 으로 만들고, 태그된 사람이 수락해야 식사 기록에 들어간다.
     * 값이 늘 수 있어 MySQL ENUM 대신 VARCHAR 로 둔다(db/article_tag_status.sql).
     * DB 기본값 ACCEPTED 는 이 열이 생기기 전 태그와 이전 버전 앱이 넣는 태그를 예전처럼 확정으로 두기 위한 것이다.
     */
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'ACCEPTED'") // db/article_tag_status.sql 과 같음. 앱이 넣는 새 태그는 언제나 PENDING 을 직접 넣는다
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private TagStatus status;

    /** 수락·거절·해제·빼기가 일어난 시각(KST). 대기 중이면 null. */
    @Column(name = "responded_at")
    private LocalDateTime respondedAt;

    @Builder
    private ArticleTag(MemberEntity taggedMember, Article article) {
        this.taggedMember = java.util.Objects.requireNonNull(taggedMember, "taggedMember must not be null");
        this.article      = java.util.Objects.requireNonNull(article, "article must not be null");
        this.status       = TagStatus.PENDING;
    }

    public boolean isTagged(Long memberId) {
        return taggedMember.getId().equals(memberId);
    }

    public void accept(LocalDateTime now) {
        this.status = TagStatus.ACCEPTED;
        this.respondedAt = now;
    }

    /** 끝난 상태(거절·해제·빼기)로 바꾼다. 끝난 태그는 다시 열지 않는다. */
    public void close(TagStatus closed, LocalDateTime now) {
        if (!closed.isClosed()) throw new IllegalArgumentException("not a closed status: " + closed);
        this.status = closed;
        this.respondedAt = now;
    }

    /** 글쓴이가 뺐던(WITHDRAWN) 태그를 글 고치기에서 다시 넣을 때. 다시 대기 상태가 된다. */
    public void reopen() {
        if (status != TagStatus.WITHDRAWN) throw new IllegalStateException("only withdrawn tag can reopen: " + status);
        this.status = TagStatus.PENDING;
        this.respondedAt = null;
    }

    /** 편의 팩토리 (선택) */
    public static ArticleTag of(MemberEntity taggedMember, Article article) {
        return ArticleTag.builder().taggedMember(taggedMember).article(article).build();
    }
}
