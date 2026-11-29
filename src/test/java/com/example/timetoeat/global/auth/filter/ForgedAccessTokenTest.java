package com.example.timetoeat.global.auth.filter;

import com.example.timetoeat.global.auth.jwt.JwtProvider;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Date;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 서버가 받아 주면 안 되는 access 토큰이 Authorization 헤더로 오면
 * 컨트롤러까지 가지 않고 401 로 끝나야 한다. Client 는 401 일 때만 refresh 를 한다.
 */
class ForgedAccessTokenTest {

    private static final String SECRET = "test-secret-test-secret-test-secret-test-secret-0123456789";
    private static final SecretKey KEY = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
    private static final SecretKey OTHER_KEY = Keys.hmacShaKeyFor(
            "another-secret-another-secret-another-secret-0123456789".getBytes(StandardCharsets.UTF_8));

    private final JwtProvider jwtProvider = new JwtProvider(SECRET);
    private final JwtVerificationFilter verificationFilter = new JwtVerificationFilter(null, jwtProvider);
    private final JwtExceptionFilter exceptionFilter = new JwtExceptionFilter();

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    private static String access(SecretKey key, String sub) {
        Date now = new Date();
        return Jwts.builder()
                .subject(sub)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + 60_000))
                .claim("username", "친구1")
                .claim("email", "a@example.com")
                .claim("role", "ROLE_MEMBER")
                .signWith(key)
                .compact();
    }

    private static String b64(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    /** 보안 필터 두 개를 실제 순서(예외 필터 → 검증 필터)대로 돌린다. */
    private MockHttpServletResponse call(String token, AtomicBoolean reached) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/members/me");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();
        FilterChain controller = (req, res) -> reached.set(true);
        FilterChain afterException = (req, res) -> verificationFilter.doFilter(req, res, controller);
        exceptionFilter.doFilter(request, response, afterException);
        return response;
    }

    private void assertRejected(String token) throws Exception {
        AtomicBoolean reached = new AtomicBoolean(false);
        MockHttpServletResponse response = call(token, reached);
        assertThat(response.getStatus()).isEqualTo(401);
        assertThat(response.getContentAsString()).contains("REQUEST_010");
        assertThat(reached).isFalse();
        assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
    }

    @Test
    void 정상_토큰은_통과한다() throws Exception {
        AtomicBoolean reached = new AtomicBoolean(false);
        MockHttpServletResponse response = call(access(KEY, "1"), reached);
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(reached).isTrue();
    }

    @Test
    void 다른_키로_서명한_토큰은_401() throws Exception {
        assertRejected(access(OTHER_KEY, "1"));
    }

    @Test
    void 서명_끝을_바꾼_토큰은_401() throws Exception {
        String[] p = access(KEY, "1").split("\\.");
        String sig = p[2].substring(0, p[2].length() - 4) + (p[2].endsWith("AAAA") ? "BBBB" : "AAAA");
        assertRejected(p[0] + "." + p[1] + "." + sig);
    }

    @Test
    void 내용만_바꾸고_서명은_그대로인_토큰은_401() throws Exception {
        String[] p = access(KEY, "1").split("\\.");
        String body = b64("{\"sub\":\"2\",\"exp\":" + (System.currentTimeMillis() / 1000 + 60)
                + ",\"username\":\"친구2\",\"email\":\"b@example.com\",\"role\":\"ROLE_MEMBER\"}");
        assertRejected(p[0] + "." + body + "." + p[2]);
    }

    @Test
    void 서명이_없는_alg_none_토큰은_401() throws Exception {
        String body = b64("{\"sub\":\"1\",\"exp\":" + (System.currentTimeMillis() / 1000 + 60)
                + ",\"username\":\"친구1\",\"email\":\"a@example.com\",\"role\":\"ROLE_MEMBER\"}");
        assertRejected(b64("{\"alg\":\"none\"}") + "." + body + ".");
    }

    @Test
    void refresh_토큰을_access_자리에_넣으면_401() throws Exception {
        Date now = new Date();
        String refresh = Jwts.builder()
                .subject("1")
                .issuedAt(now)
                .expiration(new Date(now.getTime() + 60_000))
                .claim("typ", "refresh")
                .id("r-1")
                .signWith(KEY)
                .compact();
        assertRejected(refresh);
    }

    @Test
    void 역할_값이_없는_토큰은_401() throws Exception {
        Date now = new Date();
        String noRole = Jwts.builder()
                .subject("1")
                .issuedAt(now)
                .expiration(new Date(now.getTime() + 60_000))
                .claim("username", "친구1")
                .signWith(KEY)
                .compact();
        assertRejected(noRole);
    }

    @Test
    void 형식이_깨진_토큰은_401() throws Exception {
        assertRejected("not-a-jwt");
    }
}
