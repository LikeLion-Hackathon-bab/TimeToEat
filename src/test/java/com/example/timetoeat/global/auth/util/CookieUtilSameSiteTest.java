package com.example.timetoeat.global.auth.util;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.junit.jupiter.api.Assertions.*;

/** refresh 쿠키 SameSite: 기본 Lax, AUTH_COOKIE_SAMESITE 로 Strict/Lax/None, 모르는 값은 Lax. */
class CookieUtilSameSiteTest {
    @Test
    void parsesConfiguredValue() {
        assertEquals("Lax", CookieUtil.sameSite(null));
        assertEquals("Lax", CookieUtil.sameSite(" "));
        assertEquals("None", CookieUtil.sameSite("none"));
        assertEquals("Strict", CookieUtil.sameSite(" STRICT "));
        assertEquals("Lax", CookieUtil.sameSite("bogus"));
    }

    @Test
    void refreshCookieUsesDefaultSameSite() {
        var res = new MockHttpServletResponse();
        CookieUtil.addCookie(res, CookieUtil.REFRESH_TOKEN_COOKIE_NAME, "v", 60);
        String header = res.getHeader("Set-Cookie");
        assertTrue(header.contains("SameSite=" + CookieUtil.SAME_SITE_DEFAULT), header);
        assertTrue(header.contains("Secure") && header.contains("HttpOnly"), header);
        if (System.getenv("AUTH_COOKIE_SAMESITE") == null) assertTrue(header.contains("SameSite=Lax"), header);
    }
}
