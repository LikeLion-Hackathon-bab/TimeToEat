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

    /** 사장님 서류(비공개) 키 owner-docs/{회원번호}/{날짜}/{uuid}.{확장자}. Socket 이 CDN 주소 없이 올린다 */
    private static final Pattern OWNER_DOC = Pattern.compile(
            "^owner-docs/([1-9][0-9]{0,18})/\\d{4}-\\d{2}-\\d{2}/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.[a-z0-9]{2,5}$");

    private UploadKeys() {}

    /** 키가 이 회원이 올린 비공개 서류 키이면 그 키. 주소(https://…)는 받지 않는다 */
    public static Optional<String> ownerDoc(String key, Long memberId) {
        if (key == null || memberId == null) return Optional.empty();
        var m = OWNER_DOC.matcher(key.strip());
        return m.matches() && m.group(1).equals(String.valueOf(memberId)) ? Optional.of(key.strip()) : Optional.empty();
    }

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
