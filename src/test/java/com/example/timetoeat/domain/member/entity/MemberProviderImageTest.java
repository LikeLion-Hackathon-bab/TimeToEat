package com.example.timetoeat.domain.member.entity;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MemberProviderImageTest {
    private static final String KAKAO_NEW = "https://k.kakaocdn.net/dn/new/img_640x640.jpg";

    private static MemberEntity member(String image) {
        return MemberEntity.builder().username("김민준").email("a@b.c").profileImageUrl(image).build();
    }

    @Test void emptyImageIsFilled() {
        var m = member(null);
        assertTrue(m.refreshProviderImage(KAKAO_NEW, false));
        assertEquals(KAKAO_NEW, m.getProfileImageUrl());
    }

    @Test void oldKakaoImageIsReplaced() {
        var m = member("https://k.kakaocdn.net/dn/old/img.jpg");
        assertTrue(m.refreshProviderImage(KAKAO_NEW, true));
        assertEquals(KAKAO_NEW, m.getProfileImageUrl());
    }

    @Test void uploadedImageIsKept() {
        var uploaded = "https://d1234.cloudfront.net/profile/7.jpg";
        var m = member(uploaded);
        assertFalse(m.refreshProviderImage(KAKAO_NEW, false));
        assertEquals(uploaded, m.getProfileImageUrl());
    }

    @Test void noKakaoImageChangesNothing() {
        var m = member("https://k.kakaocdn.net/dn/old/img.jpg");
        assertFalse(m.refreshProviderImage(null, true));
        assertEquals("https://k.kakaocdn.net/dn/old/img.jpg", m.getProfileImageUrl());
    }
}
