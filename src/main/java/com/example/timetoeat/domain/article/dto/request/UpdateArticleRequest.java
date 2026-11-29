package com.example.timetoeat.domain.article.dto.request;

import com.example.timetoeat.domain.article.entity.UploadMethod;
import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 글 고치기(PUT /api/v1/articles/{id}). 고친 뒤의 모습을 통째로 보낸다.
 * 빠진 값은 "그대로"가 아니라 "없음"이다(식당 null = 식당 빼기, 태그 [] = 태그 모두 빼기).
 * 화면은 상세를 받아 둔 값에 고친 부분만 바꿔 보낸다. 태그는 상세의 editTagMemberIds(대기 + 수락)에서 시작한다.
 * taggedMemberIds(수락만)를 그대로 보내면 대기 중인 태그가 빠진다.
 * 식당을 빼려면 restaurant 를 null 로 보낸다. 식당 칸이 모두 비어 있는 객체는 400 이다.
 * 같은 요청을 다시 보내면(응답을 못 받은 경우) version 이 이미 올라 409 가 난다. 이때는 상세를 다시 받아 비교한다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class UpdateArticleRequest {

    /** 상세에서 받은 version. 다른 기기에서 먼저 고쳤으면 409. */
    @NotNull(message = "version 이 필요합니다.")
    private Long version;

    @NotBlank
    @Size(max = 1024)
    private String imageUrl;

    /** 사진을 바꿀 때만 본다. 안 바꾸면 원래 값을 그대로 둔다. */
    private UploadMethod method;

    @NotNull(message = "식사 시간을 입력해야 합니다.")
    @JsonFormat(pattern = "HH:mm:ss")
    private LocalTime mealTime;

    @Valid
    private RestaurantRequest restaurant;

    @JsonSetter(nulls = Nulls.AS_EMPTY)
    @Size(max = CreateArticleRequest.MAX_TAGS, message = "태그는 " + CreateArticleRequest.MAX_TAGS + "명까지 할 수 있습니다.")
    private List<@NotNull Long> taggedMemberIds = new ArrayList<>();

    @Builder
    private UpdateArticleRequest(Long version, String imageUrl, UploadMethod method, LocalTime mealTime,
                                 RestaurantRequest restaurant, List<Long> taggedMemberIds) {
        this.version = version;
        this.imageUrl = imageUrl;
        this.method = method;
        this.mealTime = mealTime;
        this.restaurant = restaurant;
        this.taggedMemberIds = (taggedMemberIds != null) ? taggedMemberIds : new ArrayList<>();
    }
}
