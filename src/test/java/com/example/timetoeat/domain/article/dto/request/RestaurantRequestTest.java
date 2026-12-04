package com.example.timetoeat.domain.article.dto.request;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class RestaurantRequestTest {

    @Test
    void keepsOnlyIdLinkQueryAndLabel() {
        var s = RestaurantRequest.builder().placeId("123")
                .placeUrl("http://place.map.kakao.com/123").query("  김밥  천국 ").label(" 우리 단골 ").build().toSnapshot();
        assertEquals("123", s.getPlaceId());
        assertEquals("http://place.map.kakao.com/123", s.getPlaceUrl());
        assertEquals("김밥 천국", s.getQuery());
        assertEquals("우리 단골", s.getLabel());
    }

    @Test
    void rebuildsLinkThatIsNotTheSamePlace() {
        assertEquals("https://place.map.kakao.com/123",
                RestaurantRequest.builder().placeId("123").placeUrl("https://evil.example/123").build().toSnapshot().getPlaceUrl());
        assertEquals("https://place.map.kakao.com/123",
                RestaurantRequest.builder().placeId("123").placeUrl("https://place.map.kakao.com/999").build().toSnapshot().getPlaceUrl());
    }

    @Test
    void blankTextBecomesNull() {
        var s = RestaurantRequest.builder().placeId("1").query(" ").label("").build().toSnapshot();
        assertNull(s.getQuery());
        assertNull(s.getLabel());
    }
}
