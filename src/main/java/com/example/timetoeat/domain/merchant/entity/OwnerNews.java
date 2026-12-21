package com.example.timetoeat.domain.merchant.entity;

import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.OnDelete;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.type.SqlTypes;

import java.time.LocalDateTime;

/**
 * 사장님이 쓴 동네소식(#805). 알림 표에 복사하지 않고 동네소식 목록을 읽을 때 합친다(고치기·내리기가 바로 보인다).
 * 종류는 동네소식의 상권·할인·식사 칸(COMMERCIAL_NEWS, DISCOUNT_NEWS, MEAL_NEWS)만. 열 형식은 db/owner_web.sql 과 같다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "owner_news", indexes = {
        @Index(name = "idx_owner_news_merchant", columnList = "merchant_id, id"),
        @Index(name = "idx_owner_news_feed", columnList = "status, start_at, end_at")
})
public class OwnerNews extends BaseTimeEntity {

    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "merchant_id", nullable = false, foreignKey = @ForeignKey(name = "fk_owner_news_merchant"))
    @OnDelete(action = OnDeleteAction.CASCADE)
    private Merchant merchant;

    @Column(name = "author_id", nullable = false)
    private Long authorId;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "kind", nullable = false, length = 30)
    private NotificationType kind;

    @Column(name = "title", nullable = false, length = 60)
    private String title;

    @Column(name = "body", nullable = false, length = 1000)
    private String body;

    @Column(name = "image_url", length = 500)
    private String imageUrl;

    @Column(name = "start_at", nullable = false)
    private LocalDateTime startAt;

    @Column(name = "end_at", nullable = false)
    private LocalDateTime endAt;

    @Enumerated(EnumType.STRING)
    @JdbcTypeCode(SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private OwnerNewsStatus status;

    @Column(name = "hidden_reason", length = 300)
    private String hiddenReason;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    public OwnerNews(Merchant merchant, Long authorId, NotificationType kind, String title, String body, String imageUrl,
                     LocalDateTime startAt, LocalDateTime endAt) {
        this.merchant = merchant;
        this.authorId = authorId;
        this.status = OwnerNewsStatus.POSTED;
        edit(kind, title, body, imageUrl, startAt, endAt);
    }

    public void edit(NotificationType kind, String title, String body, String imageUrl, LocalDateTime startAt, LocalDateTime endAt) {
        this.kind = kind;
        this.title = title;
        this.body = body;
        this.imageUrl = imageUrl;
        this.startAt = startAt;
        this.endAt = endAt;
    }

    public void hide(String reason) {
        this.status = OwnerNewsStatus.HIDDEN;
        this.hiddenReason = reason;
    }

    public void delete() { this.status = OwnerNewsStatus.DELETED; }
}
