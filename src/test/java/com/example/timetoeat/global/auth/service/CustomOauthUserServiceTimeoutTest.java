package com.example.timetoeat.global.auth.service;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;

import java.net.InetSocketAddress;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SB-2·PB-2: 카카오 userinfo 가 답하지 않아도 로그인 요청은 읽기 제한(5초) 안에 실패로 끝난다. */
class CustomOauthUserServiceTimeoutTest {
    private final CountDownLatch release = new CountDownLatch(1);
    private HttpServer kakao;

    @AfterEach
    void stop() {
        release.countDown();
        if (kakao != null) kakao.stop(0);
    }

    private OAuth2UserRequest request(int status, boolean hang) throws Exception {
        kakao = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        kakao.createContext("/v2/user/me", ex -> {
            if (hang) {
                try { release.await(); } catch (InterruptedException ignored) { }
            }
            byte[] body = "{\"msg\":\"no\",\"code\":-401}".getBytes();
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        kakao.setExecutor(Executors.newCachedThreadPool());
        kakao.start();
        var registration = ClientRegistration.withRegistrationId("kakao")
                .clientId("fixture").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://127.0.0.1/login/oauth2/code/kakao")
                .authorizationUri("http://127.0.0.1/authorize").tokenUri("http://127.0.0.1/token")
                .userInfoUri("http://127.0.0.1:" + kakao.getAddress().getPort() + "/v2/user/me")
                .userNameAttributeName("id").build();
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "fixture-token",
                Instant.now(), Instant.now().plusSeconds(60));
        return new OAuth2UserRequest(registration, token);
    }

    @Test
    void hangingUserInfoFailsWithinReadTimeout() throws Exception {
        // 회원 저장까지 가지 않으므로 MemberService 는 필요 없다
        var service = new CustomOauthUserService(null);
        var req = request(200, true);
        long start = System.nanoTime();
        assertThrows(OAuth2AuthenticationException.class, () -> service.loadUser(req));
        long tookMs = (System.nanoTime() - start) / 1_000_000;
        // 시간 제한이 없으면 release 전까지(무기한) 여기서 멈춘다
        assertTrue(tookMs >= CustomOauthUserService.READ_TIMEOUT_MS - 500 && tookMs < CustomOauthUserService.READ_TIMEOUT_MS + 2000,
                "읽기 제한 " + CustomOauthUserService.READ_TIMEOUT_MS + "ms 인데 " + tookMs + "ms 걸림");
    }

    @Test
    void errorStatusIsAuthenticationFailure() throws Exception {
        var service = new CustomOauthUserService(null);
        var req = request(401, false);
        assertThrows(OAuth2AuthenticationException.class, () -> service.loadUser(req));
    }
}
