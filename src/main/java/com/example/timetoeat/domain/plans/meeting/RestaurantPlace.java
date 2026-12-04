package com.example.timetoeat.domain.plans.meeting;

/**
 * 옛 Socket 이 보내던 식당 위치(#470). 이제 카카오 장소 ID·장소 페이지만 쓰고
 * 함께 오던 좌표·주소는 받지 않는다(카카오 운영정책, #484). 새 Socket 은 restaurantRef 를 보낸다.
 */
public record RestaurantPlace(String placeId, String placeUrl) {}
