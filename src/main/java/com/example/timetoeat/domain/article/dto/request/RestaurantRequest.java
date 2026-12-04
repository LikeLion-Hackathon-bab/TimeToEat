package com.example.timetoeat.domain.article.dto.request;

import com.example.timetoeat.domain.article.entity.RestaurantSnapshot;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.*;

/**
 * 글에 붙일 식당(#485). 카카오 이름·주소·좌표는 받지 않는다(보내도 무시).
 * placeUrl 은 같은 ID 의 카카오 장소 페이지만 받고, 아니면 ID 로 만든다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RestaurantRequest {

    private static final java.util.regex.Pattern KAKAO_URL =
            java.util.regex.Pattern.compile("https?://place\\.map\\.kakao\\.com/(\\d{1,20})");

    @NotBlank
    @Pattern(regexp = "^\\d{1,20}$", message = "식당을 다시 골라 주세요.")
    private String placeId;

    @Size(max = 1024)
    private String placeUrl;

    /** 사용자가 친 검색어. 다시 찾을 때 쓴다 */
    @Size(max = 100)
    private String query;

    /** 사용자가 직접 쓴 식당 이름(선택) */
    @Size(max = 40, message = "식당 이름은 40자까지 쓸 수 있어요.")
    private String label;

    @Builder
    private RestaurantRequest(String placeId, String placeUrl, String query, String label) {
        this.placeId = placeId;
        this.placeUrl = placeUrl;
        this.query = query;
        this.label = label;
    }

    public RestaurantSnapshot toSnapshot() {
        var m = placeUrl == null ? null : KAKAO_URL.matcher(placeUrl);
        String url = m != null && m.matches() && m.group(1).equals(placeId)
                ? placeUrl : "https://place.map.kakao.com/" + placeId;
        return RestaurantSnapshot.builder()
                .placeId(placeId)
                .placeUrl(url)
                .query(clean(query))
                .label(clean(label))
                .build();
    }

    private static String clean(String s) {
        if (s == null) return null;
        var t = s.strip().replaceAll("\\s+", " ");
        return t.isEmpty() ? null : t;
    }
}
