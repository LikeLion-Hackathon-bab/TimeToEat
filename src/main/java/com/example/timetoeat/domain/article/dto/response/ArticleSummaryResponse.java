package com.example.timetoeat.domain.article.dto.response;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.entity.ArticleVisibility;
import lombok.*;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ArticleSummaryResponse {

    private Long articleId;
    private Long authorId;
    private String authorUsername;

    private String imageUrl;

    private LocalDate mealDate;
    private LocalTime mealTime;

    private String restaurantName;

    // restaurantName 은 사용자가 쓴 식당 이름(없으면 null). 카카오 이름은 화면이 restaurant.query 로 다시 찾는다(#485).
    private ArticleDetailResponse.RestaurantInfo restaurant;

    private int likeCount;
    private int commentCount;

    private boolean likedByMe;

    private LocalDateTime createdAt;
    private LocalDateTime expiresAt;

    private List<Long> taggedMemberIds;

    // 사진을 올린 방법(CAMERA/ALBUM). 이 값이 저장되기 전 글은 null.
    private UploadMethod method;

    // 마지막으로 고친 시각. 고친 적 없으면 null(#423).
    private LocalDateTime editedAt;

    // 공개 범위(FRIENDS/PRIVATE)
    private ArticleVisibility visibility;

    @Builder
    private ArticleSummaryResponse(Long articleId, Long authorId, String authorUsername, String imageUrl,
                                   LocalDate mealDate, LocalTime mealTime, String restaurantName,
                                   ArticleDetailResponse.RestaurantInfo restaurant,
                                   int likeCount, int commentCount, boolean likedByMe,
                                   LocalDateTime createdAt, LocalDateTime expiresAt,
                                   List<Long> taggedMemberIds, UploadMethod method, LocalDateTime editedAt,
                                   ArticleVisibility visibility) {

        this.articleId = articleId;
        this.authorId = authorId;
        this.authorUsername = authorUsername;
        this.imageUrl = imageUrl;
        this.mealDate = mealDate;
        this.mealTime = mealTime;
        this.restaurantName = restaurantName;
        this.restaurant = restaurant;
        this.likeCount = likeCount;
        this.commentCount = commentCount;
        this.likedByMe = likedByMe;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.taggedMemberIds = taggedMemberIds;
        this.method = method;
        this.editedAt = editedAt;
        this.visibility = visibility;
    }

    public static ArticleSummaryResponse from(Article article, boolean likedByMe, List<Long> taggedMemberIds) {

        return ArticleSummaryResponse.builder()
                .articleId(article.getId())
                .authorId(article.getAuthor().getId())
                .authorUsername(article.getAuthor().getUsername())
                .imageUrl(article.getImageUrl())
                .mealDate(article.getMealDate())
                .mealTime(article.getMealTime())
                .restaurantName(article.getRestaurant() != null ? article.getRestaurant().getLabel() : null)
                .restaurant(ArticleDetailResponse.RestaurantInfo.from(article.getRestaurant()))
                .likeCount(article.getLikeCount())
                .commentCount(article.getCommentCount())
                .likedByMe(likedByMe)
                .createdAt(article.getCreatedAt())
                .expiresAt(article.getExpiresAt())
                .taggedMemberIds(taggedMemberIds)
                .method(article.getMethod())
                .editedAt(article.getEditedAt())
                .visibility(article.getVisibility())
                .build();
    }

}
