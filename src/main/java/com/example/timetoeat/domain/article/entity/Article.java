package com.example.timetoeat.domain.article.entity;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.global.util.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Objects;

@Getter
@Entity
@Table(
        name = "article",
        indexes = {
                @Index(name = "idx_article_created_at", columnList = "created_at"),
                @Index(name = "idx_article_author_created_at", columnList = "author_id, created_at")
        }
)@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Article extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false)
    private MemberEntity author;

    @Column(nullable = false, length = 1024)
    private String imageUrl;

    @Column(nullable = false)
    private LocalDate mealDate;  // 날짜

    @Column(nullable = false)
    private LocalTime mealTime;  // 시간

    @Embedded
    @AttributeOverrides({
            @AttributeOverride(
                    name = "placeUrl",
                    column = @Column(name = "restaurant_place_url", length = 1024)
            )
    })
    private RestaurantSnapshot restaurant;

    // 사진을 올린 방법(CAMERA/ALBUM). 이 열이 생기기 전 글은 NULL.
    // ENUM 열은 값 추가 때마다 ALTER가 필요해(invitation_cancel.sql 참고) VARCHAR로 둔다.
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "upload_method", length = 16)
    private UploadMethod method;

    // 공개 범위. VARCHAR 로 둬 값이 늘어도 ALTER 가 필요 없다(article_visibility.sql).
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "visibility", nullable = false, length = 16)
    private ArticleVisibility visibility = ArticleVisibility.FRIENDS;

    @Column(nullable = false)
    private int likeCount = 0;

    @Column(nullable = false)
    private int commentCount = 0;

    @Version
    private Long version;

    @Builder
    private Article(MemberEntity author, String imageUrl, LocalDate mealDate, LocalTime mealTime, RestaurantSnapshot restaurant,
                    UploadMethod method, ArticleVisibility visibility) {
        this.author = Objects.requireNonNull(author, "author must not be null");
        this.imageUrl = Objects.requireNonNull(imageUrl, "imageUrl must not be null");
        this.mealDate = Objects.requireNonNull(mealDate, "mealDate must not be null");
        this.mealTime = Objects.requireNonNull(mealTime, "mealTime must not be null");
        this.restaurant = restaurant; // 선택값
        this.method = method;         // 선택값(요청에서는 필수)
        this.visibility = (visibility != null) ? visibility : ArticleVisibility.FRIENDS;
    }

    public boolean isPrivate() {
        return visibility == ArticleVisibility.PRIVATE;
    }

    // 권한 체크
    public boolean isAuthoredBy(Long memberId) {
        return author != null && Objects.equals(author.getId(), memberId);
    }

    // 게시글 작성 24시간 후 만료 (홈에서만 숨김)
    @Transient
    public LocalDateTime getExpiresAt() {
        return getCreatedAt().plus(Duration.ofHours(24));
    }
    // now(시각)와 비교하여, 홈 피드 만료 여부 확인
    @Transient
    public boolean isExpiredForHome(LocalDateTime now) {
        return getExpiresAt().isBefore(now);
    }
}
