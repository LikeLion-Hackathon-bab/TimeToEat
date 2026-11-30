package com.example.timetoeat.qa.tx;

import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.service.NotificationCommandService;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.example.timetoeat.global.auth.service.CustomOauthUserService;
import com.example.timetoeat.qa.QaIntegrationSupport;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

/**
 * #401: 같은 자원에 동시에 들어온 요청이 유일 키 충돌·지운 행 갱신으로 500 이 나던 곳.
 * 실제 MySQL 에서 100개 스레드를 CountDownLatch 로 한꺼번에 출발시킨다. 500 은 0건, 행 개수는 정확해야 한다.
 */
@AutoConfigureMockMvc
class ConflictNo500IT extends QaIntegrationSupport {
    static final int N = 100;

    @Autowired MockMvc mvc;
    @Autowired CustomOauthUserService oauthUsers;
    @Autowired NotificationCommandService notifications;

    private HttpServer kakao;
    private volatile String userJson;

    @BeforeEach void startFakeKakao() throws Exception {
        kakao = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        kakao.setExecutor(Executors.newFixedThreadPool(16));
        kakao.createContext("/v2/user/me", ex -> {
            byte[] body = userJson.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json;charset=UTF-8");
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
        });
        kakao.start();
    }

    @AfterEach void stopFakeKakao() { kakao.stop(0); }

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** n 개를 동시에 출발시키고 결과(HTTP 상태 또는 예외)를 모은다. */
    private <T> List<Object> race(int n, IntFunction<T> work) throws Exception {
        var ready = new CountDownLatch(n);
        var go = new CountDownLatch(1);
        var pool = Executors.newFixedThreadPool(n);
        var fs = new ArrayList<Future<Object>>();
        for (int i = 0; i < n; i++) {
            int k = i;
            fs.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                try { return (Object) work.apply(k); } catch (Throwable t) { return t; }
            }));
        }
        ready.await(30, TimeUnit.SECONDS);
        go.countDown();
        var out = new ArrayList<Object>();
        for (var f : fs) out.add(f.get(120, TimeUnit.SECONDS));
        pool.shutdownNow();
        return out;
    }

    private int status(org.springframework.test.web.servlet.RequestBuilder req) {
        try {
            return mvc.perform(req).andReturn().getResponse().getStatus();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private static Map<String, Integer> tally(List<Object> results) {
        var m = new TreeMap<String, Integer>();
        for (var r : results) {
            String key = r instanceof Throwable t ? t.getClass().getSimpleName() + ": "
                    + String.valueOf(t.getMessage()).replaceAll("\\s+", " ").substring(0, Math.min(100, String.valueOf(t.getMessage()).length()))
                    : String.valueOf(r);
            m.merge(key, 1, Integer::sum);
        }
        return m;
    }

    private static long count5xxOrError(List<Object> results) {
        return results.stream().filter(r -> r instanceof Throwable || (r instanceof Integer s && s >= 500)).count();
    }

    private OAuth2UserRequest kakaoRequest() {
        var registration = ClientRegistration.withRegistrationId("kakao")
                .clientId("fixture").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("http://127.0.0.1/login/oauth2/code/kakao")
                .authorizationUri("http://127.0.0.1/authorize").tokenUri("http://127.0.0.1/token")
                .userInfoUri("http://127.0.0.1:" + kakao.getAddress().getPort() + "/v2/user/me")
                .userNameAttributeName("id").build();
        var token = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "fixture-token", Instant.now(), Instant.now().plusSeconds(60));
        return new OAuth2UserRequest(registration, token);
    }

    @Test
    void sameKakaoFirstLoginAtOnceMakesOneMemberAndEveryoneLogsIn() throws Exception {
        long kakaoId = System.nanoTime();
        userJson = "{\"id\":" + kakaoId + ",\"kakao_account\":{\"profile\":{\"nickname\":\"동시\"}}}";
        var req = kakaoRequest();
        var results = race(N, k -> ((CustomOauth2User) oauthUsers.loadUser(req)).getMemberId());
        String providerId = "kakao_" + kakaoId;
        int accounts = jdbc.queryForObject("select count(*) from social_account where provider_id=?", Integer.class, providerId);
        int memberRows = jdbc.queryForObject("select count(*) from member where email=?", Integer.class,
                "kakao_" + kakaoId + "@users.noreply.babmuckdang");
        System.out.println("REVIEW #401 login: " + tally(results) + " social_account=" + accounts + " member=" + memberRows);
        assertEquals(0, count5xxOrError(results), tally(results).toString());
        assertEquals(1, accounts);
        assertEquals(1, memberRows);
        assertEquals(1, results.stream().distinct().count(), "모두 같은 회원으로 로그인: " + tally(results));
    }

    @Test
    void sameTokenRegisteredAtOnceKeepsOneRow() throws Exception {
        long me = member("같은토큰").getId();
        String token = "same-" + me;
        String body = "{\"token\":\"" + token + "\",\"platform\":\"web\"}";
        var results = race(N, k -> status(post("/api/v1/push/tokens").with(as(me))
                .contentType(MediaType.APPLICATION_JSON).content(body)));
        int rows = jdbc.queryForObject("select count(*) from push_token where token=?", Integer.class, token);
        System.out.println("REVIEW #401 push same: " + tally(results) + " rows=" + rows);
        assertEquals(0, count5xxOrError(results), tally(results).toString());
        assertEquals(Map.of("204", N), tally(results));
        assertEquals(1, rows);
    }

    @Test
    void sameTokenFromManyAccountsAtOnceEndsWithOneOwner() throws Exception {
        var people = new ArrayList<Long>();
        for (int i = 0; i < 20; i++) people.add(member("공용기기" + i).getId());
        String token = "shared-" + people.get(0);
        String body = "{\"token\":\"" + token + "\",\"platform\":\"web\"}";
        var results = race(people.size(), k -> status(post("/api/v1/push/tokens").with(as(people.get(k)))
                .contentType(MediaType.APPLICATION_JSON).content(body)));
        int rows = jdbc.queryForObject("select count(*) from push_token where token=?", Integer.class, token);
        System.out.println("REVIEW #401 push shared: " + tally(results) + " rows=" + rows);
        assertEquals(0, count5xxOrError(results), tally(results).toString());
        assertEquals(1, rows);
    }

    @Test
    void manyDifferentTokensAtOnceStayWithinCap() throws Exception {
        long me = member("토큰폭주").getId();
        var results = race(N, k -> status(post("/api/v1/push/tokens").with(as(me))
                .contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"many-" + me + "-" + k + "\",\"platform\":\"web\"}")));
        int rows = jdbc.queryForObject("select count(*) from push_token where member_id=?", Integer.class, me);
        System.out.println("REVIEW #401 push cap: " + tally(results) + " rows=" + rows);
        assertEquals(0, count5xxOrError(results), tally(results).toString());
        assertEquals(10, rows, "회원당 10개");
    }

    private long newNotification(long receiver) {
        String key = "QA401:" + UUID.randomUUID();
        notifications.notify(receiver, NotificationType.INVITATION_SENT, "제목", "본문", "/x", key);
        return jdbc.queryForObject("select id from notification where dedup_key=?", Long.class, key);
    }

    @Test
    void deletingTheSameNotificationAtOnceIsOne204AndThe404s() throws Exception {
        long me = member("이중삭제").getId();
        long id = newNotification(me);
        var results = race(N, k -> status(delete("/api/v1/notifications/" + id).with(as(me))));
        int rows = jdbc.queryForObject("select count(*) from notification where id=?", Integer.class, id);
        var t = tally(results);
        System.out.println("REVIEW #401 notif delete: " + t + " rows=" + rows);
        assertEquals(0, count5xxOrError(results), t.toString());
        assertEquals(1, t.getOrDefault("204", 0), t.toString());
        assertEquals(N - 1, t.getOrDefault("404", 0), t.toString());
        assertEquals(0, rows);
    }

    @Test
    void readAndDeleteAtOnceNever500() throws Exception {
        long me = member("읽고지우기").getId();
        long id = newNotification(me);
        var results = race(N, k -> k % 2 == 0
                ? status(patch("/api/v1/notifications/" + id + "/read").with(as(me)))
                : status(delete("/api/v1/notifications/" + id).with(as(me))));
        int rows = jdbc.queryForObject("select count(*) from notification where id=?", Integer.class, id);
        var t = tally(results);
        System.out.println("REVIEW #401 notif read+delete: " + t + " rows=" + rows);
        assertEquals(0, count5xxOrError(results), t.toString());
        assertEquals(0, rows);
        assertTrue(t.keySet().stream().allMatch(s -> s.equals("204") || s.equals("404")), t.toString());
    }

    @Test
    void readingTheSameNotificationAtOnceIsIdempotent() throws Exception {
        long me = member("동시읽음").getId();
        long id = newNotification(me);
        var results = race(N, k -> status(patch("/api/v1/notifications/" + id + "/read").with(as(me))));
        var t = tally(results);
        System.out.println("REVIEW #401 notif read: " + t);
        assertEquals(Map.of("204", N), t);
        assertEquals(Boolean.TRUE, jdbc.queryForObject("select is_read from notification where id=?", Boolean.class, id));
    }
}
