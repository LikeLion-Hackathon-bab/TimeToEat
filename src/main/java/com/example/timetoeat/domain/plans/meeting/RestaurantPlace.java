package com.example.timetoeat.domain.plans.meeting;

import java.util.Optional;

/**
 * 결과 저장 때 Socket 이 함께 보내는 식당 위치(#470). 선택 값이다.
 * 값이 이상해도 결과 저장을 실패시키지 않는다(400이면 대기실이 닫힌다). 대신 저장하지 않는다.
 */
public record RestaurantPlace(String placeId, Double lat, Double lng, String address, String placeUrl) {
    /** 한국과 그 주변만 받는다. 0,0 같은 빈 값도 걸러진다. */
    static boolean inKorea(Double lat, Double lng) {
        return lat != null && lng != null && Double.isFinite(lat) && Double.isFinite(lng)
                && lat > 32 && lat < 39.5 && lng > 124 && lng < 132.5;
    }

    private static String text(String value, int max) {
        if (value == null) return null;
        var trimmed = value.strip();
        return trimmed.isEmpty() || trimmed.length() > max ? null : trimmed;
    }

    /** 카카오 장소 주소처럼 http(s)만 받는다. 화면이 링크로 열기 때문이다. */
    private static String url(String value) {
        var v = text(value, 512);
        return v != null && (v.startsWith("https://") || v.startsWith("http://")) ? v : null;
    }

    /** 저장할 수 있는 값만 남긴다. 좌표가 없거나 이상하면 비운다. */
    Optional<RestaurantPlace> sanitized() {
        if (!inKorea(lat, lng)) return Optional.empty();
        return Optional.of(new RestaurantPlace(text(placeId, 64), lat, lng, text(address, 255), url(placeUrl)));
    }

    static RestaurantPlace of(MeetingPlace row) {
        return new RestaurantPlace(row.getPlaceId(), row.getLat(), row.getLng(), row.getAddress(), row.getPlaceUrl());
    }
}
