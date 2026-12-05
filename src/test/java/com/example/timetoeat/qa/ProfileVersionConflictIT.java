package com.example.timetoeat.qa;

import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 두 기기에서 내 정보를 고칠 때(E2E-03-E02, #349). 화면이 읽은 버전이 서버 값과 다르면 409, 앞 저장은 그대로.
 * 버전을 안 보내는 옛 화면은 지금처럼 저장된다.
 */
@AutoConfigureMockMvc
class ProfileVersionConflictIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private String detail(long me) throws Exception {
        return mvc.perform(get("/api/v1/members/me/profile/detail").with(as(me)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    private long num(String json, String path) {
        return ((Number) JsonPath.read(json, path)).longValue();
    }

    private int saveProfile(long me, String body) throws Exception {
        return mvc.perform(patch("/api/v1/members/me/profile").with(as(me))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
    }

    private int savePrefs(long me, String body) throws Exception {
        return mvc.perform(post("/api/v1/preferences/onboarding").with(as(me))
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse().getStatus();
    }

    @Test
    void staleDeviceGets409AndFirstSaveStays() throws Exception {
        var me = member("민준");
        jdbc.update("update member set bio='점심은 든든하게' where id=?", me.getId());

        // 두 기기가 같은 내용을 읽는다
        String seen = detail(me.getId());
        long v = num(seen, "$.data.version");
        long r = num(seen, "$.data.preferenceRevision");
        assertEquals(0, r);

        // 기기 1: 소개 수정 → 204, 버전 +1
        assertEquals(204, saveProfile(me.getId(), "{\"userName\":\"민준\",\"bio\":\"새 소개\",\"version\":" + v + ",\"preferenceRevision\":" + r + "}"));
        assertEquals(v + 1, num(detail(me.getId()), "$.data.version"));

        // 기기 2: 예전 소개를 보던 채로 이름만 고침 → 409, 기기 1 소개 그대로
        mvc.perform(patch("/api/v1/members/me/profile").with(as(me.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userName\":\"민준2\",\"bio\":\"점심은 든든하게\",\"version\":" + v + ",\"preferenceRevision\":" + r + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROFILE_VERSION_CONFLICT"));
        assertEquals("민준|새 소개", jdbc.queryForObject("select concat(username,'|',bio) from member where id=?", String.class, me.getId()));

        // 최신 버전으로 다시 저장하면 된다
        long latest = num(detail(me.getId()), "$.data.version");
        assertEquals(204, saveProfile(me.getId(), "{\"userName\":\"민준2\",\"bio\":\"새 소개\",\"version\":" + latest + "}"));
        assertEquals("민준2|새 소개", jdbc.queryForObject("select concat(username,'|',bio) from member where id=?", String.class, me.getId()));
    }

    @Test
    void sameContentAgainKeepsVersionSoRetryDoesNotConflict() throws Exception {
        var me = member("서연");
        long v = num(detail(me.getId()), "$.data.version");
        assertEquals(204, saveProfile(me.getId(), "{\"userName\":\"서연\",\"bio\":\"소개\",\"version\":" + v + "}"));
        // 바뀐 것 없이 다시 저장하면 버전이 그대로다(다른 기기의 화면이 괜히 낡은 것이 되지 않게)
        long v1 = num(detail(me.getId()), "$.data.version");
        assertEquals(204, saveProfile(me.getId(), "{\"userName\":\"서연\",\"bio\":\"소개\",\"version\":" + v1 + "}"));
        assertEquals(v1, num(detail(me.getId()), "$.data.version"));
    }

    @Test
    void preferenceChangedOnOtherDeviceBlocksProfileSaveAndStalePreferenceSave() throws Exception {
        var me = member("지호");
        String seen = detail(me.getId());
        long v = num(seen, "$.data.version");
        long r = num(seen, "$.data.preferenceRevision");

        // 기기 1: 취향만 바꿈(내 정보 버전은 그대로, 취향 버전 +1)
        assertEquals(204, savePrefs(me.getId(), "{\"likedCodes\":[\"90010001\"],\"expectedRevision\":" + r + "}"));

        // 기기 2: 이름을 고치며 예전 취향 버전을 보냄 → 409, 이름도 안 바뀜(프로필만 저장되고 취향은 실패하는 반쪽 저장 방지)
        assertEquals(409, saveProfile(me.getId(), "{\"userName\":\"지호2\",\"version\":" + v + ",\"preferenceRevision\":" + r + "}"));
        assertEquals("지호", jdbc.queryForObject("select username from member where id=?", String.class, me.getId()));

        // 기기 2: 예전 취향 버전으로 취향 저장 → 409, 기기 1 취향 그대로
        mvc.perform(post("/api/v1/preferences/onboarding").with(as(me.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"likedCodes\":[\"90010009\"],\"expectedRevision\":" + r + "}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PREFERENCE_REVISION_CONFLICT"));
        assertEquals("90010001", jdbc.queryForObject(
                "select food_code from member_food_preference where member_id=? and type='LIKE'", String.class, me.getId()));
    }

    @Test
    void oldClientWithoutVersionStillSaves() throws Exception {
        var me = member("옛화면");
        assertEquals(204, saveProfile(me.getId(), "{\"userName\":\"옛화면\",\"bio\":\"버전 없음\"}"));
        assertEquals(204, savePrefs(me.getId(), "{\"likedCodes\":[\"90010001\"]}"));
        assertEquals(204, savePrefs(me.getId(), "{\"likedCodes\":[\"90010009\"]}"));
        assertEquals("버전 없음", jdbc.queryForObject("select bio from member where id=?", String.class, me.getId()));
    }

    @Test
    void otherMembersDetailHasNoVersions() throws Exception {
        var me = onboarded(member("본인")); // 가입을 마치지 않은 회원의 상세는 남에게 404(V-03)
        var other = member("남");
        mvc.perform(get("/api/v1/members/" + me.getId() + "/profile/detail").with(as(other.getId())))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").doesNotExist())
                .andExpect(jsonPath("$.data.preferenceRevision").doesNotExist());
    }

    @Test
    void twoDevicesSavingAtOnceWithSameVersionOnlyOneWins() throws Exception {
        for (int round = 0; round < 5; round++) {
            var me = member("동시" + round);
            long v = num(detail(me.getId()), "$.data.version");
            long r = num(detail(me.getId()), "$.data.preferenceRevision");
            var pool = Executors.newFixedThreadPool(4);
            var go = new CountDownLatch(1);
            List<Callable<Integer>> jobs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                String body = "{\"userName\":\"기기" + i + "\",\"version\":" + v + "}";
                jobs.add(() -> { go.await(); return saveProfile(me.getId(), body); });
                String pbody = "{\"likedCodes\":[\"" + (i == 0 ? "90010001" : "90010009") + "\"],\"expectedRevision\":" + r + "}";
                jobs.add(() -> { go.await(); return savePrefs(me.getId(), pbody); });
            }
            List<Future<Integer>> results = new ArrayList<>();
            for (var j : jobs) results.add(pool.submit(j));
            go.countDown();
            int profileOk = 0, profileConflict = 0, prefOk = 0, prefConflict = 0;
            for (int i = 0; i < results.size(); i++) {
                int s = results.get(i).get();
                if (i % 2 == 0) { if (s == 204) profileOk++; else if (s == 409) profileConflict++; }
                else { if (s == 204) prefOk++; else if (s == 409) prefConflict++; }
            }
            pool.shutdown();
            assertEquals(1, profileOk, "내 정보 저장은 하나만 통과");
            assertEquals(1, profileConflict);
            assertEquals(1, prefOk, "취향 저장은 하나만 통과");
            assertEquals(1, prefConflict);
            assertEquals(1, jdbc.queryForObject("select count(*) from member_food_preference where member_id=?", Integer.class, me.getId()));
        }
    }

    @Test
    void withdrawnWhileWaitingCannotRewriteProfile() throws Exception {
        var me = member("떠난사람");
        long v = num(detail(me.getId()), "$.data.version");
        // 상태 확인을 지난 요청이 잠금을 기다리는 사이 탈퇴가 끝난 상태와 같다(시험 인증은 상태 필터를 거치지 않는다)
        jdbc.update("update member set status='WITHDRAWN', username='탈퇴한 회원', bio=null where id=?", me.getId());
        mvc.perform(patch("/api/v1/members/me/profile").with(as(me.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"userName\":\"되살린 이름\",\"bio\":\"소개\",\"version\":" + v + "}"))
                .andExpect(jsonPath("$.code").value("MEMBER_WITHDRAWN"));
        mvc.perform(post("/api/v1/preferences/onboarding").with(as(me.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"likedCodes\":[\"90010001\"],\"expectedRevision\":0}"))
                .andExpect(jsonPath("$.code").value("MEMBER_WITHDRAWN"));
        assertEquals("탈퇴한 회원", jdbc.queryForObject("select username from member where id=?", String.class, me.getId()));
        assertEquals(0, jdbc.queryForObject("select count(*) from member_food_preference where member_id=?", Integer.class, me.getId()));
    }
}
