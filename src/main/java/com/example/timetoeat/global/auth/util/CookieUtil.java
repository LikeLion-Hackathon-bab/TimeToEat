package com.example.timetoeat.global.auth.util;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;

import java.util.Optional;

public class CookieUtil {
    public static final String REFRESH_TOKEN_COOKIE_NAME = "refreshToken";
    private static final String COOKIE_DOMAIN = System.getenv().getOrDefault("AUTH_COOKIE_DOMAIN", "");
    /**
     * refresh 쿠키 SameSite. 기본 Lax: 운영 Client 는 Vercel rewrite(/api, /oauth2, /login/oauth2)로 API 를
     * 같은 출처에서 부르므로 쿠키가 1st-party 다. 카카오 콜백은 최상위 GET 이동이라 Lax 로도 쿠키가 간다.
     * Lax 는 다른 사이트에서 보낸 POST(로그아웃·갱신 CSRF)에 쿠키를 싣지 않는다.
     * Client 가 다른 사이트에서 API 를 직접 부르는 환경만 AUTH_COOKIE_SAMESITE=None 으로 둔다.
     */
    static final String SAME_SITE_DEFAULT = sameSite(System.getenv("AUTH_COOKIE_SAMESITE"));

    static String sameSite(String configured) {
        if (configured == null || configured.isBlank()) return "Lax";
        for (String v : new String[]{"Strict", "Lax", "None"}) {
            if (v.equalsIgnoreCase(configured.trim())) return v;
        }
        return "Lax";
    }

    public static Optional<Cookie> getCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (cookie.getName().equals(name)) {
                    return Optional.of(cookie);
                }
            }
        }
        return Optional.empty();
    }

    public static void addCookie(HttpServletResponse response, String name, String value, int maxAgeSeconds) {
        addCookie(response, name, value, maxAgeSeconds, COOKIE_DOMAIN, SAME_SITE_DEFAULT);
    }

    public static void addCookie(HttpServletResponse response, String name, String value,
                                 int maxAgeSeconds, String domain, String sameSite) {
        ResponseCookie cookie = ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(true)
                .path("/")
                .domain(domain == null || domain.isBlank() ? null : domain)
                .maxAge(maxAgeSeconds)
                .sameSite(sameSite)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public static void deleteCookie(HttpServletRequest request, HttpServletResponse response, String name) {
        ResponseCookie c1 = ResponseCookie.from(name, "")
                .httpOnly(true).secure(true).path("/")
                .domain(COOKIE_DOMAIN.isBlank() ? null : COOKIE_DOMAIN).maxAge(0).sameSite(SAME_SITE_DEFAULT).build();
        response.addHeader(HttpHeaders.SET_COOKIE, c1.toString());

        ResponseCookie c2 = ResponseCookie.from(name, "")
                .httpOnly(true).secure(true).path("/").maxAge(0).sameSite(SAME_SITE_DEFAULT).build();
        response.addHeader(HttpHeaders.SET_COOKIE, c2.toString());
    }

    public static String extractFromCookieHeader(String cookieHeader, String name) {
        if (cookieHeader == null) return null;
        String[] parts = cookieHeader.split(";");
        for (String part : parts) {
            String[] nv = part.trim().split("=", 2);
            if (nv.length == 2 && nv[0].trim().equals(name)) {
                return nv[1].trim();
            }
        }
        return null;
    }
}
