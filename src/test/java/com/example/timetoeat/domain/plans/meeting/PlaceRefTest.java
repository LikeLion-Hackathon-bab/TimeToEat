package com.example.timetoeat.domain.plans.meeting;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlaceRefTest {
    @Test
    void keepsIdLinkQueryAndNearOnly() {
        var raw = new PlaceRef("123", "http://place.map.kakao.com/123", "  김치  찌개 ",
                new PlaceRef("9", null, "마포", new PlaceRef(null, null, "합정", null, null, null, null), null, null, null),
                "FD6", null, null);
        var p = PlaceRef.sanitize(raw).orElseThrow();
        assertEquals("123", p.placeId());
        assertEquals("http://place.map.kakao.com/123", p.placeUrl());
        assertEquals("김치 찌개", p.query());
        assertEquals("FD6", p.group());
        assertEquals("https://place.map.kakao.com/9", p.near().placeUrl());
        assertEquals("합정", p.near().near().query());
        assertFalse(p.toJson().contains("lat"));
    }

    @Test
    void dropsBadValues() {
        // 다른 id 의 링크, 외부 링크는 id 로 다시 만든다. 숫자가 아닌 id 는 버린다
        assertEquals("https://place.map.kakao.com/1",
                PlaceRef.sanitize(new PlaceRef("1", "http://place.map.kakao.com/2", "a", null, null, null, null)).orElseThrow().placeUrl());
        var bad = PlaceRef.sanitize(new PlaceRef("1a", "javascript:alert(1)", "a", null, "fd6", null, null)).orElseThrow();
        assertNull(bad.placeId());
        assertNull(bad.placeUrl());
        assertNull(bad.group());
        assertTrue(PlaceRef.sanitize(new PlaceRef("1", null, " ", null, null, null, null)).isEmpty());
        assertTrue(PlaceRef.sanitize(new PlaceRef("1", null, "x".repeat(101), null, null, null, null)).isEmpty());
        assertTrue(PlaceRef.sanitize(null).isEmpty());
    }

    @Test
    void pointKeepsOnlyCoordinates() {
        var p = PlaceRef.sanitize(new PlaceRef("1", null, "a", null, null, 37.5, 127.0)).orElseThrow();
        assertEquals(new PlaceRef(null, null, null, null, null, 37.5, 127.0), p);
        assertTrue(PlaceRef.sanitize(new PlaceRef(null, null, null, null, null, 91.0, 127.0)).isEmpty());
    }

    @Test
    void nearIsLimitedToThreeLevels() {
        PlaceRef deep = new PlaceRef(null, null, "d", null, null, null, null);
        for (var q : new String[]{"c", "b", "a"}) deep = new PlaceRef(null, null, q, deep, null, null, null);
        var p = PlaceRef.sanitize(deep).orElseThrow();
        assertEquals("c", p.near().near().query());
        assertNull(p.near().near().near());
    }

    @Test
    void jsonRoundTrip() {
        var p = PlaceRef.sanitize(new PlaceRef("5", null, "초밥", new PlaceRef(null, null, null, null, null, 37.5, 127.0),
                "FD6", null, null)).orElseThrow();
        assertEquals(p, PlaceRef.fromJson(p.toJson()));
        assertNull(PlaceRef.fromJson("{broken"));
    }
}
