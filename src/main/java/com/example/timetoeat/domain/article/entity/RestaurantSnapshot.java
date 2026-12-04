package com.example.timetoeat.domain.article.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import lombok.*;

/**
 * 글에 붙인 식당(#485). 카카오 로컬 API 결과(이름·주소·전화·분류·좌표)는 저장하지 않는다.
 * 카카오가 저장해도 된다고 한 값은 장소 ID와 장소 페이지 주소뿐이다(데브톡 151647, 151727).
 * query 는 사용자가 친 검색어, label 은 사용자가 직접 쓴 식당 이름(카카오 이름을 미리 채우지 않는다).
 * 화면은 query 로 카카오에 다시 검색해 placeId 가 같은 결과를 보여 준다.
 */
@Getter
@Embeddable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor
@Builder
public class RestaurantSnapshot {

    private String placeId;
    private String placeUrl;

    @Column(name = "restaurant_query", length = 100)
    private String query;

    @Column(name = "restaurant_label", length = 40)
    private String label;
}
