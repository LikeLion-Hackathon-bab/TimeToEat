package com.example.timetoeat.domain.merchant.service;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 사진 주소에서 그 회원의 저장소 키만 꺼낸다(Socket 의 한 장 지우기 규칙과 같다) */
class UploadKeysTest {
    private static final String U = "0f0e0d0c-0b0a-4909-8807-060504030201";

    @Test
    void 본인_글_사진만_키가_된다() {
        assertEquals(Optional.of("articles/7/2026-12-13/" + U + ".jpg"),
                UploadKeys.ofMember("https://cdn.example.com/articles/7/2026-12-13/" + U + ".jpg", 7L));
        assertEquals(Optional.of("articles/7/2026-12-13/" + U + ".webp"),
                UploadKeys.ofMember(" https://bucket.s3.ap-northeast-2.amazonaws.com/articles/7/2026-12-13/" + U + ".webp?x=1 ", 7L));
        for (String bad : new String[]{
                "https://cdn.example.com/articles/77/2026-12-13/" + U + ".jpg",
                "https://cdn.example.com/profiles/7/2026-12-13/" + U + ".jpg",
                "https://cdn.example.com/articles/7/2026-12-13/../8/" + U + ".jpg",
                "https://cdn.example.com/articles/7/",
                "https://cdn.example.com/articles/7/2026-12-13/" + U.toUpperCase() + ".jpg",
                "https://cdn.example.com/owner/cert.jpg",
                "not a url", ""}) {
            assertEquals(Optional.empty(), UploadKeys.ofMember(bad, 7L), bad);
        }
        assertEquals(Optional.empty(), UploadKeys.ofMember(null, 7L));
        assertEquals(Optional.empty(), UploadKeys.ofMember("https://cdn.example.com/articles/7/2026-12-13/" + U + ".jpg", null));
    }

    @Test
    void 본인_비공개_서류_키만_받고_주소는_받지_않는다() {
        String key = "owner-docs/7/2026-12-16/" + U + ".jpg";
        assertEquals(Optional.of(key), UploadKeys.ownerDoc(key, 7L));
        assertEquals(Optional.of(key), UploadKeys.ownerDoc(" " + key + " ", 7L));
        for (String bad : new String[]{
                "owner-docs/77/2026-12-16/" + U + ".jpg",
                "articles/7/2026-12-16/" + U + ".jpg",
                "https://cdn.example.com/" + key,
                "/" + key,
                "owner-docs/7/2026-12-16/../8/" + U + ".jpg",
                "owner-docs/7/", ""}) {
            assertEquals(Optional.empty(), UploadKeys.ownerDoc(bad, 7L), bad);
        }
        assertEquals(Optional.empty(), UploadKeys.ownerDoc(null, 7L));
        assertEquals(Optional.empty(), UploadKeys.ownerDoc(key, null));
    }
}
