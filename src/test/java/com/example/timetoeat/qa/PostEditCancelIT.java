package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** E2E-11 공고 수정(PATCH /posts/{id})·취소(POST /posts/{id}/cancel). */
@AutoConfigureMockMvc
class PostEditCancelIT extends QaQueueListenerSupport {
    private static final DateTimeFormatter MIN = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired ParticipationUseCase apply;

    @BeforeEach void resetSocket() { reset(socket); }

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    /** meetingAt 은 한국 벽시계다. 시험 JVM 은 TZ=UTC 일 수 있다. */
    private static LocalDateTime seoulNow() { return LocalDateTime.now(ZoneId.of("Asia/Seoul")).withSecond(0).withNano(0); }

    /** 만날 시간 내일, 모집 마감 2시간 뒤인 OPEN 공고. */
    private PostEntity recruit(MemberEntity owner, int target) {
        var now = seoulNow();
        return savePost(owner, target, Status.OPEN, now.plusHours(2), now.plusDays(1));
    }

    private void join(PostEntity p, MemberEntity... people) {
        for (var m : people) participations.save(new ParticipationEntity(p, m));
    }

    private org.springframework.test.web.servlet.ResultActions edit(MemberEntity who, long id, String json) throws Exception {
        return mvc.perform(patch("/api/v1/posts/{id}", id).with(as(who))
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private org.springframework.test.web.servlet.ResultActions cancel(MemberEntity who, long id) throws Exception {
        return mvc.perform(post("/api/v1/posts/{id}/cancel", id).with(as(who)));
    }

    private String col(String column, long id) {
        return jdbc.queryForObject("select " + column + " from post where id=?", String.class, id);
    }

    /** 알림은 커밋 뒤 따로 만든다. 최대 5초 기다린다. */
    private int waitNotifications(long receiver, String type, int want) throws InterruptedException {
        int n = 0;
        for (int i = 0; i < 50; i++) {
            n = jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, receiver, type);
            if (n >= want) return n;
            Thread.sleep(100);
        }
        return n;
    }

    private int notifications(long receiver, String type) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, receiver, type);
    }

    // ---------- 수정 ----------

    @Test
    void messageAndCountEditKeepsParticipantsAndBumpsVersion() throws Exception {
        var a = member("작성"); var b = member("참여");
        var p = recruit(a, 3);
        join(p, b);
        edit(a, p.getId(), "{\"message\":\"  저녁으로 바꿔요 \",\"targetCount\":4,\"version\":0}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.message").value("저녁으로 바꿔요"))
                .andExpect(jsonPath("$.data.targetCount").value(4))
                .andExpect(jsonPath("$.data.version").value(1))
                .andExpect(jsonPath("$.data.status").value("OPEN"))
                .andExpect(jsonPath("$.data.participants.length()").value(1));
        assertEquals(1, participationRows(p.getId()));
        assertEquals("1", col("version", p.getId()));
        Thread.sleep(300);
        assertEquals(0, notifications(b.getId(), "ANNOUNCEMENT_UPDATED"));
        // 목록에도 같은 값
        mvc.perform(get("/api/v1/posts/{id}", p.getId()).with(as(b)))
                .andExpect(jsonPath("$.data.message").value("저녁으로 바꿔요"))
                .andExpect(jsonPath("$.data.version").value(1));
    }

    @Test
    void scheduleChangeReleasesParticipantsAndNotifiesThem() throws Exception {
        var a = member("작성"); var b = member("참여1"); var c = member("참여2");
        var p = recruit(a, 3);
        join(p, b, c);
        var earlier = seoulNow().plusMinutes(50); // 모집 마감(2시간 뒤)보다 이르다
        edit(a, p.getId(), "{\"meetingAt\":\"" + earlier.format(MIN) + "\",\"location\":\"역삼역\",\"version\":0}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.location").value("역삼역"))
                .andExpect(jsonPath("$.data.meetingAt").value(org.hamcrest.Matchers.startsWith(earlier.format(MIN))))
                .andExpect(jsonPath("$.data.participants.length()").value(0))
                .andExpect(jsonPath("$.data.version").value(1));
        assertEquals(0, participationRows(p.getId()));
        // 모집 마감이 만나기 30분 전보다 늦지 않게 당겨진다(N-B2)
        var expiredAt = jdbc.queryForObject("select expired_at from post where id=?", LocalDateTime.class, p.getId());
        assertFalse(expiredAt.isAfter(earlier.withSecond(0).withNano(0).minusMinutes(30)), "expiredAt=" + expiredAt);
        assertEquals(1, waitNotifications(b.getId(), "ANNOUNCEMENT_UPDATED", 1));
        assertEquals(1, waitNotifications(c.getId(), "ANNOUNCEMENT_UPDATED", 1));
        assertEquals(0, notifications(a.getId(), "ANNOUNCEMENT_UPDATED"));
        // 다시 참여하면 바뀐 내용으로 들어간다
        assertTrue(apply.apply(new MemberId(b.getId()), new PostId(p.getId())));
        assertEquals(1, participationRows(p.getId()));
    }

    @Test
    void sameValuesAreANoOp() throws Exception {
        var a = member("작성");
        var p = recruit(a, 2);
        edit(a, p.getId(), "{\"message\":\"점심 같이\",\"location\":\"강남역\",\"targetCount\":2,\"version\":0}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(0));
    }

    @Test
    void sameLocationWithSpacesDoesNotReleaseParticipants() throws Exception {
        var a = member("작성"); var b = member("참여");
        var p = savePost(a, 3, Status.OPEN, seoulNow().plusHours(2), seoulNow().plusDays(1));
        jdbc.update("update post set location=' 강남역 ' where id=?", p.getId());
        join(p, b);
        edit(a, p.getId(), "{\"location\":\"강남역\",\"message\":\"바꿈\",\"version\":0}").andExpect(status().isOk());
        assertEquals(1, participationRows(p.getId()));
        assertEquals(" 강남역 ", col("location", p.getId()));
    }

    @Test
    void staleVersionIsRejectedAndNothingChanges() throws Exception {
        var a = member("작성");
        var p = recruit(a, 2);
        edit(a, p.getId(), "{\"message\":\"첫 수정\",\"version\":0}").andExpect(status().isOk());
        edit(a, p.getId(), "{\"message\":\"늦은 수정\",\"version\":0}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("먼저 수정되었습니다")));
        assertEquals("첫 수정", col("message", p.getId()));
        assertEquals("1", col("version", p.getId()));
    }

    @Test
    void onlyTheOwnerCanEdit() throws Exception {
        var a = member("작성"); var x = member("남");
        var p = recruit(a, 2);
        edit(x, p.getId(), "{\"message\":\"내가 고침\",\"version\":0}").andExpect(status().isForbidden());
        mvc.perform(patch("/api/v1/posts/{id}", p.getId()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"message\":\"로그인 없음\",\"version\":0}")).andExpect(status().isUnauthorized());
        edit(a, 987654321L, "{\"message\":\"없는 공고\",\"version\":0}").andExpect(status().isNotFound());
        assertEquals("점심 같이", col("message", p.getId()));
        assertEquals("0", col("version", p.getId()));
    }

    @Test
    void targetCountMustStayAboveCurrentParticipants() throws Exception {
        var a = member("작성"); var b = member("참여1"); var c = member("참여2");
        var p = recruit(a, 4);
        join(p, b, c);
        edit(a, p.getId(), "{\"targetCount\":2,\"version\":0}")
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("참여한 인원보다 많아야")));
        edit(a, p.getId(), "{\"targetCount\":1,\"version\":0}").andExpect(status().isConflict());
        assertEquals("4", col("target_count", p.getId()));
        edit(a, p.getId(), "{\"targetCount\":3,\"version\":0}").andExpect(status().isOk());
        assertEquals(2, participationRows(p.getId()));
    }

    @Test
    void invalidValuesAre400AndNothingChanges() throws Exception {
        var a = member("작성");
        var p = recruit(a, 2);
        String past = seoulNow().minusMinutes(1).format(MIN);
        edit(a, p.getId(), "{\"meetingAt\":\"" + past + "\",\"version\":0}").andExpect(status().isBadRequest());
        edit(a, p.getId(), "{\"message\":\"   \",\"version\":0}").andExpect(status().isBadRequest());
        edit(a, p.getId(), "{\"message\":\"" + "가".repeat(101) + "\",\"version\":0}").andExpect(status().isBadRequest());
        edit(a, p.getId(), "{\"location\":\"\",\"version\":0}").andExpect(status().isBadRequest());
        edit(a, p.getId(), "{\"targetCount\":0,\"version\":0}").andExpect(status().isBadRequest());
        edit(a, p.getId(), "{\"message\":\"버전 없음\"}").andExpect(status().isBadRequest());
        edit(a, p.getId(), "{\"message\":\"" + "가".repeat(100) + "\",\"version\":0}").andExpect(status().isOk());
        assertEquals("1", col("version", p.getId()));
    }

    @Test
    void closedExpiredAndCanceledPostsCannotBeEdited() throws Exception {
        var a = member("작성");
        var closed = recruit(a, 2);
        join(closed, member("참여")); // 참여자가 있어야 마감된다(#478)
        mvc.perform(post("/api/v1/posts/{id}/close", closed.getId()).with(as(a))).andExpect(status().isOk());
        edit(a, closed.getId(), "{\"message\":\"마감 뒤\",\"version\":0}").andExpect(status().isConflict());

        var stale = savePost(a, 2, Status.OPEN, seoulNow().minusMinutes(1), seoulNow().plusDays(1)); // 지연 만료
        edit(a, stale.getId(), "{\"message\":\"만료 뒤\",\"version\":0}").andExpect(status().isConflict());

        var canceled = recruit(a, 2);
        cancel(a, canceled.getId()).andExpect(status().isOk());
        edit(a, canceled.getId(), "{\"message\":\"취소 뒤\",\"version\":1}").andExpect(status().isConflict());
        assertEquals("점심 같이", col("message", canceled.getId()));
    }

    // ---------- 취소 ----------

    @Test
    void cancelOpenPostNotifiesParticipantsAndHidesIt() throws Exception {
        var a = member("작성"); var b = member("참여"); var c = member("새로");
        var p = recruit(a, 3);
        join(p, b);
        cancel(a, p.getId())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.closeReason").doesNotExist())
                .andExpect(jsonPath("$.data.version").value(1));
        assertEquals("CANCELED", col("status", p.getId()));
        assertEquals(1, waitNotifications(b.getId(), "ANNOUNCEMENT_CANCELED", 1));
        assertEquals(0, notifications(a.getId(), "ANNOUNCEMENT_CANCELED"));
        verify(socket, never()).closeCanceledAnnouncement(anyLong(), anyLong());
        // 목록에서 빠지고, 새 참여·마감·참여 취소는 409
        mvc.perform(get("/api/v1/posts").with(as(c)))
                .andExpect(jsonPath("$.data[?(@.postId == " + p.getId() + ")]").isEmpty());
        mvc.perform(post("/api/v1/participate/{id}", p.getId()).with(as(c))).andExpect(status().isConflict());
        mvc.perform(post("/api/v1/posts/{id}/close", p.getId()).with(as(a))).andExpect(status().isConflict());
        mvc.perform(delete("/api/v1/participate/{id}", p.getId()).with(as(b))).andExpect(status().isConflict());
        assertEquals("CANCELED", col("status", p.getId()));
        // 다시 보내도 같은 결과, 알림도 한 번
        cancel(a, p.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(1));
        Thread.sleep(300);
        assertEquals(1, notifications(b.getId(), "ANNOUNCEMENT_CANCELED"));
    }

    @Test
    void onlyTheOwnerCanCancel() throws Exception {
        var a = member("작성"); var b = member("참여");
        var p = recruit(a, 3);
        join(p, b);
        cancel(b, p.getId()).andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/posts/{id}/cancel", p.getId())).andExpect(status().isUnauthorized());
        cancel(a, 987654321L).andExpect(status().isNotFound());
        assertEquals("OPEN", col("status", p.getId()));
    }

    @Test
    void cancelDuringCoordinationClosesTheRoom() throws Exception {
        var a = member("작성"); var b = member("참여");
        var p = recruit(a, 1);
        assertTrue(apply.apply(new MemberId(b.getId()), new PostId(p.getId()))); // 인원이 차서 CLOSED, 대기실 생김
        assertEquals("CLOSED", col("status", p.getId()));
        mvc.perform(get("/api/v1/meetings/rooms").with(as(b)))
                .andExpect(jsonPath("$.data[?(@.id == " + p.getId() + ")]").isNotEmpty());
        cancel(a, p.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("CANCELED"));
        verify(socket, timeout(2000)).closeCanceledAnnouncement(p.getId(), a.getId());
        assertEquals(1, waitNotifications(b.getId(), "ANNOUNCEMENT_CANCELED", 1));
        // 대기실 목록·입장에서 빠지고, 늦게 온 확정 결과도 붙지 않는다
        mvc.perform(get("/api/v1/meetings/rooms").with(as(b)))
                .andExpect(jsonPath("$.data[?(@.id == " + p.getId() + ")]").isEmpty());
        mvc.perform(post("/api/v1/meetings/rooms/{id}/enter", p.getId()).with(as(b))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/meetings/{id}/result", p.getId()).header("X-Room-Key", ROOM_KEY)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"restaurant\":\"늦은 식당\"}"))
                .andExpect(status().isConflict());
        assertEquals(0, jdbc.queryForObject("select count(*) from confirmed_meeting where post_id=?", Integer.class, p.getId()));
    }

    @Test
    void confirmedMeetingCannotBeCanceledHere() throws Exception {
        var a = member("작성"); var b = member("참여");
        var p = recruit(a, 1);
        apply.apply(new MemberId(b.getId()), new PostId(p.getId()));
        jdbc.update("insert into confirmed_meeting(post_id, restaurant) values (?, '초밥집')", p.getId());
        cancel(a, p.getId())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("확정된 약속은 공고에서")));
        assertEquals("CLOSED", col("status", p.getId()));
        verify(socket, never()).closeCanceledAnnouncement(anyLong(), anyLong());
    }

    @Test
    void cancelAndLastJoinRaceStaysConsistent() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 10; round++) {
                var a = member("작성" + round); var b = member("참여" + round);
                var p = recruit(a, 1);
                var go = new CountDownLatch(1);
                List<Callable<Integer>> jobs = new ArrayList<>();
                jobs.add(() -> { go.await(); return cancel(a, p.getId()).andReturn().getResponse().getStatus(); });
                jobs.add(() -> { go.await(); return mvc.perform(post("/api/v1/participate/{id}", p.getId()).with(as(b)))
                        .andReturn().getResponse().getStatus(); });
                List<Future<Integer>> results = new ArrayList<>();
                for (var j : jobs) results.add(pool.submit(j));
                go.countDown();
                int cancelStatus = results.get(0).get();
                int joinStatus = results.get(1).get();
                assertEquals(200, cancelStatus, "round " + round);
                assertEquals("CANCELED", col("status", p.getId()), "round " + round);
                if (joinStatus == 200) {
                    // 참여가 먼저였다: 대기실이 생겼고 취소가 닫는다, 참여자는 알림을 받는다
                    verify(socket, timeout(2000)).closeCanceledAnnouncement(p.getId(), a.getId());
                    assertEquals(1, waitNotifications(b.getId(), "ANNOUNCEMENT_CANCELED", 1), "round " + round);
                } else {
                    assertEquals(409, joinStatus, "round " + round);
                    assertEquals(0, participationRows(p.getId()), "round " + round);
                }
                assertEquals(0, jdbc.queryForObject("select count(*) from confirmed_meeting where post_id=?", Integer.class, p.getId()));
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
