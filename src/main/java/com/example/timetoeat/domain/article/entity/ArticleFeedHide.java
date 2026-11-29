package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 회원이 자기 홈 피드에서 숨긴 글(#348). 숨긴 사람 피드에서만 빠지고 글쓴이·다른 친구에게는 그대로 보인다.
 * 관리자가 글 자체를 숨기는 것(article.hidden_at)과는 다르다.
 */
@Getter
@Entity
@Table(name = "article_feed_hide",
        uniqueConstraints = @UniqueConstraint(
                name = "uk_article_feed_hide_member_article",
                columnNames = {"member_id", "article_id"}),
        indexes = @Index(name = "idx_article_feed_hide_article", columnList = "article_id"))
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ArticleFeedHide {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false)
    @org.hibernate.annotations.OnDelete(action = org.hibernate.annotations.OnDeleteAction.CASCADE)
    private MemberEntity member;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "article_id", nullable = false)
    @org.hibernate.annotations.OnDelete(action = org.hibernate.annotations.OnDeleteAction.CASCADE)
    private Article article;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;
}
