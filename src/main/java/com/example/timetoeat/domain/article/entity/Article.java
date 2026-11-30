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
        },
        // 같은 글쓴이의 같은 작성 요청(Idempotency-Key)은 한 번만 저장한다. 키가 없는 글(NULL)은 여러 건이어도 된다.
        uniqueConstraints = @UniqueConstraint(name = "uk_article_author_idempotency_key",
                columnNames = {"author_id", "idempotency_key"})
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

    // 작성 요청의 Idempotency-Key. 응답을 못 받은 앱이 같은 요청을 다시 보내도 글이 하나만 생기게 한다. 없으면 NULL.
    @Column(name = "idempotency_key", length = 64)
    private String idempotencyKey;

    // 공개 범위. VARCHAR 로 둬 값이 늘어도 ALTER 가 필요 없다(article_visibility.sql).
    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @org.hibernate.annotations.ColumnDefault("'FRIENDS'") // SQL 과 같은 기본값. 공개 범위를 모르는 INSERT 도 친구 공개가 된다
    @Column(name = "visibility", nullable = false, length = 16)
    private ArticleVisibility visibility = ArticleVisibility.FRIENDS;

    @Column(nullable = false)
    private int likeCount = 0;

    @Column(nullable = false)
    private int commentCount = 0;

    /** 관리자가 숨긴 시각. 숨긴 글은 피드·프로필·상세에서 빠진다(TimeToEat#334). */
    @Column(name = "hidden_at")
    private java.time.LocalDateTime hiddenAt;

    // 글쓴이가 마지막으로 고친 시각(KST). 고친 적 없으면 NULL. 화면이 "수정됨"을 보일 때 쓴다(db/article_edit.sql).
    @Column(name = "edited_at")
    private LocalDateTime editedAt;

    // 고치기 요청의 version 과 비교한다(다른 기기에서 먼저 고쳤으면 409).
    // 좋아요·댓글 수는 원자 UPDATE 라 이 값을 올리지 않는다.
    @Version
    private Long version;

    @Builder
    private Article(MemberEntity author, String imageUrl, LocalDate mealDate, LocalTime mealTime, RestaurantSnapshot restaurant,
                    UploadMethod method, String idempotencyKey, ArticleVisibility visibility) {
        this.author = Objects.requireNonNull(author, "author must not be null");
        this.imageUrl = Objects.requireNonNull(imageUrl, "imageUrl must not be null");
        this.mealDate = Objects.requireNonNull(mealDate, "mealDate must not be null");
        this.mealTime = Objects.requireNonNull(mealTime, "mealTime must not be null");
        this.restaurant = restaurant; // 선택값
        this.method = method;         // 선택값(요청에서는 필수)
        this.idempotencyKey = idempotencyKey; // 선택값
        this.visibility = (visibility != null) ? visibility : ArticleVisibility.FRIENDS;
    }

    public boolean isPrivate() {
        return visibility == ArticleVisibility.PRIVATE;
    }

    /** 사진을 바꾼다. 올린 방법(CAMERA/ALBUM)도 새 사진 기준으로 바꾼다. */
    public void replacePhoto(String imageUrl, UploadMethod method) {
        this.imageUrl = Objects.requireNonNull(imageUrl, "imageUrl must not be null");
        this.method = method;
    }

    /** 끼니(식사 시각)를 바꾼다. 날짜(mealDate)는 올린 날 그대로 둔다. */
    public void changeMealTime(LocalTime mealTime) {
        this.mealTime = Objects.requireNonNull(mealTime, "mealTime must not be null");
    }

    /** 식당을 바꾸거나 뺀다(null). */
    public void changeRestaurant(RestaurantSnapshot restaurant) {
        this.restaurant = restaurant;
    }

    public void markEdited(LocalDateTime now) {
        this.editedAt = now;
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

    public boolean isHidden() { return hiddenAt != null; }

    /** 관리자 숨김·복구. */
    public void setHidden(boolean hidden, java.time.LocalDateTime now) { this.hiddenAt = hidden ? now : null; }
}
