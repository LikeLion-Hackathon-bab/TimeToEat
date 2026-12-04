package com.example.timetoeat.domain.plans.meeting;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * 장소 참조(#484). 카카오 로컬 API 결과(이름·주소·좌표·전화·분류)는 저장하지 않는다.
 * 카카오가 저장해도 된다고 답한 값은 장소 ID와 장소 페이지 주소(place_url)뿐이다(데브톡 151647, 151727).
 * 화면이 이 값으로 그때그때 카카오에 다시 검색해 이름·지도를 찾는다.
 *
 * placeId·placeUrl: 카카오 장소 ID와 장소 페이지.
 * query: 다시 찾을 검색어. 사용자가 친 말, 우리 메뉴 이름, 사용자가 쓴 공고 장소.
 * near: 검색 기준점(다른 장소 참조나 사용자가 정한 점). group: 카카오 분류 그룹(FD6 등).
 * lat·lng: 사용자가 지도에서 찍은 점만. 카카오 좌표는 받지 않는다.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PlaceRef(String placeId, String placeUrl, String query, PlaceRef near, String group,
                       Double lat, Double lng) {
    /** near 를 몇 겹까지 받는가. 식당 → 약속 장소 → 공고 장소 */
    static final int MAX_DEPTH = 3;
    static final int QUERY_MAX = 100;
    private static final Pattern ID = Pattern.compile("\\d{1,20}");
    private static final Pattern URL = Pattern.compile("https?://place\\.map\\.kakao\\.com/(\\d{1,20})");
    private static final Pattern GROUP = Pattern.compile("[A-Z]{2}\\d");
    private static final ObjectMapper JSON = JsonMapper.builder().build();

    static String kakaoUrl(String placeId) { return "https://place.map.kakao.com/" + placeId; }

    /** 받을 수 있는 값만 남긴다. 점(lat·lng)이거나 검색어가 있어야 한다. 아니면 빈 값. */
    public static Optional<PlaceRef> sanitize(PlaceRef raw) { return sanitize(raw, 1); }

    private static Optional<PlaceRef> sanitize(PlaceRef raw, int depth) {
        if (raw == null || depth > MAX_DEPTH) return Optional.empty();
        if (finite(raw.lat) && finite(raw.lng)) {
            if (Math.abs(raw.lat) > 90 || Math.abs(raw.lng) > 180) return Optional.empty();
            return Optional.of(new PlaceRef(null, null, null, null, null, raw.lat, raw.lng));
        }
        var query = raw.query == null ? "" : raw.query.strip().replaceAll("\\s+", " ");
        if (query.isEmpty() || query.length() > QUERY_MAX) return Optional.empty();
        String id = raw.placeId != null && ID.matcher(raw.placeId).matches() ? raw.placeId : null;
        String url = null;
        if (id != null) {
            var m = raw.placeUrl == null ? null : URL.matcher(raw.placeUrl);
            url = m != null && m.matches() && m.group(1).equals(id) ? raw.placeUrl : kakaoUrl(id);
        }
        var group = raw.group != null && GROUP.matcher(raw.group).matches() ? raw.group : null;
        var near = sanitize(raw.near, depth + 1).orElse(null);
        return Optional.of(new PlaceRef(id, url, query, near, group, null, null));
    }

    private static boolean finite(Double v) { return v != null && Double.isFinite(v); }

    /** 표에 넣을 글자(JSON). 너무 길면(깊은 near 등) 저장하지 않는다. */
    String toJson() {
        var json = JSON.writeValueAsString(this);
        return json.length() > 2000 ? null : json;
    }

    static PlaceRef fromJson(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            return sanitize(JSON.readValue(json, PlaceRef.class)).orElse(null);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
