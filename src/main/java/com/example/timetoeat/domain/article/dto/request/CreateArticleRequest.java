package com.example.timetoeat.domain.article.dto.request;

import com.example.timetoeat.domain.article.entity.Article;
import com.example.timetoeat.domain.article.entity.ArticleVisibility;
import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CreateArticleRequest {

    @NotBlank
    @Size(max = 1024)
    private String imageUrl;

    // mealDate는 이제 클라이언트 입력을 사용X -> 업로드 시각(now KST)의 LocalDate로 강제 설정
    private LocalDate mealDate;
    // 프론트에서 선택한 시간(예: 아침 -> "09:00:00")을 HH:mm:ss로 전달
    @NotNull(message = "식사 시간을 입력해야 합니다.")
    @JsonFormat(pattern = "HH:mm:ss")
    private LocalTime mealTime;

    @Valid
    private RestaurantRequest restaurant;

    // 친구는 최대 30명이다. 상한이 없으면 한 글에 수천 명을 태그해 태그 저장·알림·식사 상태 처리가 그만큼 늘어난다.
    public static final int MAX_TAGS = 30;

    @JsonSetter(nulls = Nulls.AS_EMPTY)
    @Size(max = MAX_TAGS, message = "태그는 " + MAX_TAGS + "명까지 할 수 있습니다.")
    private List<@NotNull Long> taggedMemberIds = new ArrayList<>();

    // <카메라로 직접 찍어서 업로드 or 앨범에서 업로드> 그대로 저장하고 응답에도 싣는다
    @NotNull
    private UploadMethod method;

    // 작성 한 번마다 앱이 만드는 값(선택). Idempotency-Key 헤더와 같은 뜻이고, 헤더가 있으면 헤더를 쓴다.
    // 헤더는 CORS 허용 목록에 있어야 브라우저가 보낼 수 있어서, 서버 배포 순서와 상관없이 보낼 수 있는 본문 값도 받는다.
    public static final String IDEMPOTENCY_KEY_PATTERN = "^[A-Za-z0-9_-]{8,64}$";

    @Pattern(regexp = IDEMPOTENCY_KEY_PATTERN, message = "idempotencyKey 형식이 올바르지 않습니다.")
    private String idempotencyKey;
    // 공개 범위. 보내지 않으면 친구 공개.
    private ArticleVisibility visibility;

    @Builder
    private CreateArticleRequest(String imageUrl, LocalDate mealDate, LocalTime mealTime,
                                 RestaurantRequest restaurant, List<Long> taggedMemberIds, UploadMethod method,
                                 ArticleVisibility visibility) {

        this.imageUrl = imageUrl;
        this.mealDate = mealDate;  // 요청값이 와도 서비스에서 무시됨
        this.mealTime = mealTime;  // 필수
        this.restaurant = restaurant;
        this.taggedMemberIds = (taggedMemberIds != null) ? taggedMemberIds : new ArrayList<>();
        this.method = method;
        this.visibility = visibility;
    }

    public ArticleVisibility resolvedVisibility() {
        return visibility != null ? visibility : ArticleVisibility.FRIENDS;
    }

    public Article toEntity(MemberEntity author, LocalDate resolvedDate, LocalTime resolvedTime, String idempotencyKey) {
        return Article.builder()
                .author(author)
                .imageUrl(imageUrl)
                .mealDate(resolvedDate)  // 서비스에서 now KST로 결정
                .mealTime(resolvedTime)  // 프론트 전달 시간
                .restaurant(restaurant != null ? restaurant.toSnapshot() : null)
                .method(method)
                .idempotencyKey(idempotencyKey)
                .visibility(resolvedVisibility())
                .build();
    }

    public boolean isCamera() { return method == UploadMethod.CAMERA; }
    public boolean isAlbum() { return method == UploadMethod.ALBUM; }
}
