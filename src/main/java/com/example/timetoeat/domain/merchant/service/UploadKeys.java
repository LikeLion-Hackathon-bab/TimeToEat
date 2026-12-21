package com.example.timetoeat.domain.merchant.service;

import java.net.URI;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 사진 주소에서 저장소 키(articles/{회원번호}/{날짜}/{uuid}.{확장자})를 꺼낸다(#805).
 * Socket 의 한 장 지우기 API 와 같은 규칙이다. 그 회원이 올린 사진이 아니면 비어 있다.
 */
public final class UploadKeys {
    private static final Pattern KEY = Pattern.compile(
            "^articles/([1-9][0-9]{0,18})/\\d{4}-\\d{2}-\\d{2}/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.[a-z0-9]{2,5}$");

    private UploadKeys() {}

    /** 주소의 경로가 이 회원이 올린 사진 키이면 그 키 */
    public static Optional<String> ofMember(String url, Long memberId) {
        if (url == null || memberId == null) return Optional.empty();
        String path;
        try {
            path = URI.create(url.strip()).getRawPath();
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (path == null || !path.startsWith("/")) return Optional.empty();
        String key = path.substring(1);
        var m = KEY.matcher(key);
        return m.matches() && m.group(1).equals(String.valueOf(memberId)) ? Optional.of(key) : Optional.empty();
    }
}
