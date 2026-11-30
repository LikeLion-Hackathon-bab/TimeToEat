package com.example.timetoeat.domain.article.dto.response;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.article.entity.ArticleVisibility;
import com.example.timetoeat.domain.article.entity.RestaurantSnapshot;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ArticleDetailResponse {

    private Long articleId;
    private Long authorId;
    private String authorUsername;

    private String imageUrl;

    private LocalDate mealDate;
    private LocalTime mealTime;

    private RestaurantInfo restaurant;

    private int likeCount;
    private int commentCount;

    private boolean likedByMe;

    private LocalDateTime createdAt;
    private LocalDateTime expiresAt;

    private List<Long> taggedMemberIds;

    // 사진을 올린 방법(CAMERA/ALBUM). 이 값이 저장되기 전 글은 null.
    private UploadMethod method;

    // 글 고치기(PUT /api/v1/articles/{id})에 다시 보낼 값. 다른 기기에서 먼저 고쳤으면 409.
    private Long version;

    // 마지막으로 고친 시각. 고친 적 없으면 null. 화면이 "수정됨"을 보인다.
    private LocalDateTime editedAt;

    // 글 고치기에 그대로 다시 보낼 태그(대기 PENDING + 수락 ACCEPTED). 글쓴이에게만 주고 다른 사람은 null.
    // taggedMemberIds 는 수락한 사람만 담아, 그것을 보내면 대기 태그가 빠진다(#423).
    private List<Long> editTagMemberIds;

    // 공개 범위(FRIENDS/PRIVATE)
    private ArticleVisibility visibility;

    // 내가 홈 피드에서 숨긴 글인지
    private boolean hiddenInMyFeed;

    @Builder
    private ArticleDetailResponse(Long articleId, Long authorId, String authorUsername, String imageUrl,
                                  LocalDate mealDate, LocalTime mealTime, RestaurantInfo restaurant,
                                  int likeCount, int commentCount, boolean likedByMe,
                                  LocalDateTime createdAt, LocalDateTime expiresAt,
                                  List<Long> taggedMemberIds, UploadMethod method, Long version,
                                  LocalDateTime editedAt, List<Long> editTagMemberIds,
                                  ArticleVisibility visibility, boolean hiddenInMyFeed) {

        this.articleId = articleId;
        this.authorId = authorId;
        this.authorUsername = authorUsername;
        this.imageUrl = imageUrl;
        this.mealDate = mealDate;
        this.mealTime = mealTime;
        this.restaurant = restaurant;
        this.likeCount = likeCount;
        this.commentCount = commentCount;
        this.likedByMe = likedByMe;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
        this.taggedMemberIds = (taggedMemberIds != null) ? taggedMemberIds : List.of();
        this.method = method;
        this.version = version;
        this.editedAt = editedAt;
        this.editTagMemberIds = editTagMemberIds;
        this.visibility = visibility;
        this.hiddenInMyFeed = hiddenInMyFeed;
    }

    public static ArticleDetailResponse from(Article article, boolean likedByMe) {
        return from(article, likedByMe, List.of());
    }

    public static ArticleDetailResponse from(Article article, boolean likedByMe, List<Long> taggedMemberIds) {
        return from(article, likedByMe, taggedMemberIds, false, null);
    }

    public static ArticleDetailResponse from(Article article, boolean likedByMe, List<Long> taggedMemberIds,
                                             boolean hiddenInMyFeed) {
        return from(article, likedByMe, taggedMemberIds, hiddenInMyFeed, null);
    }

    /** editTagMemberIds 는 글쓴이가 볼 때만 넘긴다(대기 + 수락 태그). */
    public static ArticleDetailResponse from(Article article, boolean likedByMe, List<Long> taggedMemberIds,
                                             boolean hiddenInMyFeed, List<Long> editTagMemberIds) {
        return ArticleDetailResponse.builder()
                .hiddenInMyFeed(hiddenInMyFeed)
                .articleId(article.getId())
                .authorId(article.getAuthor().getId())
                .authorUsername(article.getAuthor().getUsername())
                .imageUrl(article.getImageUrl())
                .mealDate(article.getMealDate())
                .mealTime(article.getMealTime())
                .restaurant(RestaurantInfo.from(article.getRestaurant()))
                .likeCount(article.getLikeCount())
                .commentCount(article.getCommentCount())
                .likedByMe(likedByMe)
                .createdAt(article.getCreatedAt())
                .expiresAt(article.getExpiresAt())
                .taggedMemberIds(taggedMemberIds)
                .method(article.getMethod())
                .version(article.getVersion())
                .editedAt(article.getEditedAt())
                .editTagMemberIds(editTagMemberIds)
                .visibility(article.getVisibility())
                .build();
    }

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class RestaurantInfo {
        private String placeId;
        private String placeName;
        private String addressName;
        private String roadAddressName;
        private String phoneNumber;
        private String placeUrl;

        private String categoryGroupCode;
        private String categoryGroupName;
        private String categoryName;

        private Double x;
        private Double y;

        @Builder
        private RestaurantInfo(String placeId, String placeName, String addressName, String roadAddressName,
                               String phoneNumber, String placeUrl, String categoryGroupCode,
                               String categoryGroupName, String categoryName, Double x, Double y) {

            this.placeId = placeId;
            this.placeName = placeName;
            this.addressName = addressName;
            this.roadAddressName = roadAddressName;
            this.phoneNumber = phoneNumber;
            this.placeUrl = placeUrl;
            this.categoryGroupCode = categoryGroupCode;
            this.categoryGroupName = categoryGroupName;
            this.categoryName = categoryName;
            this.x = x;
            this.y = y;
        }

        public static RestaurantInfo from(RestaurantSnapshot restaurant) {
            if (restaurant == null) {
                return null;
            }

            return RestaurantInfo.builder()
                    .placeId(restaurant.getPlaceId())
                    .placeName(restaurant.getPlaceName())
                    .addressName(restaurant.getAddressName())
                    .roadAddressName(restaurant.getRoadAddressName())
                    .phoneNumber(restaurant.getPhoneNumber())
                    .placeUrl(restaurant.getPlaceUrl())
                    .categoryGroupCode(restaurant.getCategoryGroupCode())
                    .categoryGroupName(restaurant.getCategoryGroupName())
                    .categoryName(restaurant.getCategoryName())
                    .x(restaurant.getX())
                    .y(restaurant.getY())
                    .build();

        }
    }
}
