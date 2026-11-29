package com.example.timetoeat.global.image;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** 사진 주소 저장 규칙: https·호스트 필수, user@ 금지, 허용 목록이 있으면 그 호스트만(대소문자 무시, 하위 도메인 아님). */
class ImageUrlPolicyTest {
    private final ImageUrlPolicy open = new ImageUrlPolicy("");
    private final ImageUrlPolicy cdn = new ImageUrlPolicy(" D1.cloudfront.net , media.s3.ap-northeast-2.amazonaws.com");

    @Test
    void emptyListAcceptsAnyHttpsOnly() {
        assertTrue(open.isAllowed("https://any.example/a.jpg"));
        for (String u : new String[]{null, "", "uploads/a.jpg", "/etc/hostname", "http://any.example/a.jpg",
                "javascript:alert(1)", "data:image/png;base64,AAAA", "https://u:p@any.example/a.jpg", "https:///a.jpg", "https://a b/c"}) {
            assertFalse(open.isAllowed(u), String.valueOf(u));
        }
    }

    @Test
    void listedHostsOnly() {
        assertEquals(2, cdn.allowedHosts().size());
        assertTrue(cdn.isAllowed("https://d1.cloudfront.net/articles/1/a.jpg"));
        assertTrue(cdn.isAllowed("https://MEDIA.s3.ap-northeast-2.amazonaws.com/p/a.png"));
        assertFalse(cdn.isAllowed("https://evil.example/a.jpg"));
        assertFalse(cdn.isAllowed("https://d1.cloudfront.net.evil.example/a.jpg"));
        assertFalse(cdn.isAllowed("https://x.d1.cloudfront.net/a.jpg"));
        assertFalse(cdn.isAllowed("http://d1.cloudfront.net/a.jpg"));
    }
}
