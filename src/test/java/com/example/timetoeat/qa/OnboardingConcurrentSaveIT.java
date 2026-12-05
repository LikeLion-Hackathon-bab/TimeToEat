package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.RepeatedTest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** 같은 회원의 가입·취향 저장이 동시에 들어와도 500 없이 끝나고 취향은 한 벌만 남는다(#303). 가입 저장은 하나만 통과한다(#499). */
@AutoConfigureMockMvc
class OnboardingConcurrentSaveIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private int send(long me, String path, String body) throws Exception {
        return mvc.perform(post(path).with(as(me)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andReturn().getResponse().getStatus();
    }

    private List<Integer> together(List<Callable<Integer>> tasks) throws Exception {
        var pool = Executors.newFixedThreadPool(tasks.size());
        var gate = new CountDownLatch(1);
        var futures = new ArrayList<Future<Integer>>();
        for (var t : tasks) futures.add(pool.submit(() -> { gate.await(); return t.call(); }));
        gate.countDown();
        var out = new ArrayList<Integer>();
        for (var f : futures) out.add(f.get(30, TimeUnit.SECONDS));
        pool.shutdown();
        return out;
    }

    private int rows(long me) {
        return jdbc.queryForObject("select count(*) from member_food_preference where member_id=?", Integer.class, me);
    }

    @RepeatedTest(3)
    void sameMemberOnboardingAtOnceOnlyOneSucceeds() throws Exception {
        long me = member("동시가입").getId();
        String body = "{\"userName\":\"동시\",\"likedCodes\":[\"90010001\",\"90010002\"],\"allergyCodes\":[\"90020005\"]}";
        var tasks = new ArrayList<Callable<Integer>>();
        for (int i = 0; i < 4; i++) tasks.add(() -> send(me, "/api/v1/onboarding", body));
        var statuses = together(tasks);
        assertEquals(1, statuses.stream().filter(s -> s == 204).count());
        assertEquals(3, statuses.stream().filter(s -> s == 409).count());
        assertEquals(3, rows(me));
    }

    @RepeatedTest(3)
    void onboardingAgainIsRejectedWhilePreferenceSavesSucceed() throws Exception {
        long me = member("동시수정").getId();
        // 이미 가입을 마친 회원이 두 화면에서 같은 값을 동시에 저장한다
        assertEquals(204, send(me, "/api/v1/onboarding", "{\"userName\":\"동시\",\"likedCodes\":[\"90010001\"]}"));
        String prefs = "{\"likedCodes\":[\"90010001\",\"90010003\"],\"dislikedCodes\":[\"90020008\"],\"allergyCodes\":[]}";
        String onboard = "{\"userName\":\"동시\",\"likedCodes\":[\"90010001\",\"90010003\"],\"dislikedCodes\":[\"90020008\"]}";
        var tasks = new ArrayList<Callable<Integer>>();
        for (int i = 0; i < 2; i++) {
            tasks.add(() -> send(me, "/api/v1/preferences/onboarding", prefs));
            tasks.add(() -> send(me, "/api/v1/onboarding", onboard));
        }
        assertEquals(List.of(204, 409, 204, 409), together(tasks));
        assertEquals(3, rows(me));
    }
}
