package com.example.timetoeat.domain.plans.meeting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RestaurantPlaceTest {
    @Test
    void keepsOnlyUsableValues() {
        var p = new RestaurantPlace(" 123 ", 37.6, 127.1, "  ", "https://place.map.kakao.com/123").sanitized().orElseThrow();
        assertEquals("123", p.placeId());
        assertNull(p.address());
        assertEquals("https://place.map.kakao.com/123", p.placeUrl());
        assertNull(new RestaurantPlace(null, 37.6, 127.1, null, "javascript:alert(1)").sanitized().orElseThrow().placeUrl());
        assertNull(new RestaurantPlace("x".repeat(65), 37.6, 127.1, null, null).sanitized().orElseThrow().placeId());
    }

    @Test
    void dropsMissingOrOutsideCoordinates() {
        assertTrue(new RestaurantPlace(null, null, 127.0, null, null).sanitized().isEmpty());
        assertTrue(new RestaurantPlace(null, 0.0, 0.0, null, null).sanitized().isEmpty());
        assertTrue(new RestaurantPlace(null, Double.NaN, 127.0, null, null).sanitized().isEmpty());
        assertTrue(new RestaurantPlace(null, 40.7, -74.0, null, null).sanitized().isEmpty());
    }
}
