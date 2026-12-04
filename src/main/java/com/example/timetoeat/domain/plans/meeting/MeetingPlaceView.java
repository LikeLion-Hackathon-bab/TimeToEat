package com.example.timetoeat.domain.plans.meeting;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 밥약 상세의 장소 정보(#484). 카카오 이름·좌표는 없다. 화면이 참조로 다시 찾고,
 * 못 찾으면 대체 글자와 카카오맵 링크(placeUrl)를 보인다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record MeetingPlaceView(String placeId, String placeUrl, PlaceRef locationRef, PlaceRef restaurantRef) {
    static MeetingPlaceView of(MeetingPlace row) {
        return new MeetingPlaceView(row.getPlaceId(), row.getPlaceUrl(),
                PlaceRef.fromJson(row.getLocationRef()), PlaceRef.fromJson(row.getRestaurantRef()));
    }
}
