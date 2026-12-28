package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.domain.Status;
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
import org.springframework.test.web.servlet.ResultActions;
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
import static org.mockito.Mockito.reset;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** E2E-12 빈자리 알림·구독 취소·승인제 참여. */
@AutoConfigureMockMvc
class SeatAlertApprovalIT extends QaIntegrationSupport {
    private static final DateTimeFormatter MIN = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");

    @Autowired MockMvc mvc;
    @Autowired ParticipationRepository participations;
    @Autowired com.example.timetoeat.domain.member.service.WithdrawalActivityCleanup withdrawalCleanup;

    @BeforeEach void resetSocket() { reset(socket); }

    private RequestPostProcessor as(MemberEntity m) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(m.getId(), "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private static LocalDateTime seoulNow() { return LocalDateTime.now(ZoneId.of("Asia/Seoul")).withSecond(0).withNano(0); }

    private PostEntity recruit(MemberEntity owner, int target) {
        var now = seoulNow();
        return savePost(owner, target, Status.OPEN, now.plusHours(2), now.plusDays(1));
    }

    private PostEntity approvalPost(MemberEntity owner, int target) {
        var p = recruit(owner, target);
        jdbc.update("update post set approval_required=1 where id=?", p.getId());
        return p;
    }

    private void join(PostEntity p, MemberEntity... people) {
        for (var m : people) participations.save(new ParticipationEntity(p, m));
    }

    private ResultActions subscribe(MemberEntity who, long id) throws Exception {
        return mvc.perform(post("/api/v1/subscribe/{id}", id).with(as(who)));
    }

    private ResultActions unsubscribe(MemberEntity who, long id) throws Exception {
        return mvc.perform(delete("/api/v1/subscribe/{id}", id).with(as(who)));
    }

    private ResultActions participate(MemberEntity who, long id) throws Exception {
        return mvc.perform(post("/api/v1/participate/{id}", id).with(as(who)));
    }

    private ResultActions leave(MemberEntity who, long id) throws Exception {
        return mvc.perform(delete("/api/v1/participate/{id}", id).with(as(who)));
    }

    private ResultActions getPost(MemberEntity who, long id) throws Exception {
        return mvc.perform(get("/api/v1/posts/{id}", id).with(as(who)));
    }

    private long requestId(long postId, MemberEntity m) {
        return jdbc.queryForObject("select id from participation_request where post_id=? and member_id=?", Long.class, postId, m.getId());
    }

    private ResultActions decide(MemberEntity who, long postId, long requestId, String action) throws Exception {
        return mvc.perform(post("/api/v1/posts/{p}/requests/{r}/" + action, postId, requestId).with(as(who)));
    }

    private int notifications(long receiver, String type) {
        return jdbc.queryForObject("select count(*) from notification where receiver_id=? and type=?", Integer.class, receiver, type);
    }

    /** 알림은 커밋 뒤 따로 만든다. 최대 5초 기다린다. */
    private int waitNotifications(long receiver, String type, int want) throws InterruptedException {
        int n = 0;
        for (int i = 0; i < 50; i++) {
            n = notifications(receiver, type);
            if (n >= want) return n;
            Thread.sleep(100);
        }
        return n;
    }

    // ---------- 구독·구독 취소 ----------

    @Test
    void subscribeRulesAndUnsubscribeIsIdempotent() throws Exception {
        var a = member("작성"); var b = member("참여"); var c = member("구독");
        var p = recruit(a, 3);
        join(p, b);
        subscribe(a, p.getId()).andExpect(status().isForbidden());
        subscribe(b, p.getId()).andExpect(status().isConflict());
        subscribe(c, p.getId()).andExpect(status().isOk());
        subscribe(c, p.getId()).andExpect(status().isConflict());
        getPost(c, p.getId()).andExpect(jsonPath("$.data.subscribedByMe").value(true))
                .andExpect(jsonPath("$.data.subscriptionEnded").value(false));
        mvc.perform(get("/api/v1/posts").with(as(c)))
                .andExpect(jsonPath("$.data[?(@.postId==" + p.getId() + ")].subscribedByMe").value(true));
        unsubscribe(c, p.getId()).andExpect(status().isNoContent());
        unsubscribe(c, p.getId()).andExpect(status().isNoContent());
        getPost(c, p.getId()).andExpect(jsonPath("$.data.subscribedByMe").value(false));
        assertEquals(0, jdbc.queryForObject("select count(*) from subscription where post_id=?", Integer.class, p.getId()));
    }

    @Test
    void joiningRemovesOwnSubscription() throws Exception {
        var a = member("작성"); var c = member("구독");
        var p = recruit(a, 3);
        subscribe(c, p.getId()).andExpect(status().isOk());
        participate(c, p.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("JOINED"));
        assertEquals(0, jdbc.queryForObject("select count(*) from subscription where post_id=? and member_id=?",
                Integer.class, p.getId(), c.getId()));
    }

    // ---------- 빈자리 알림 ----------

    @Test
    void leavingOpenPostAlertsSubscribersOnlyOnceAndNotParticipants() throws Exception {
        // OPEN 목표 4, 3명 참여, C 구독, D 구독 후 취소
        var a = member("작성"); var b = member("B"); var j = member("J"); var k = member("K");
        var c = member("C"); var d = member("D");
        var p = recruit(a, 4);
        join(p, b, j, k);
        subscribe(c, p.getId()).andExpect(status().isOk());
        subscribe(d, p.getId()).andExpect(status().isOk());
        unsubscribe(d, p.getId()).andExpect(status().isNoContent());

        leave(b, p.getId()).andExpect(status().isNoContent());
        assertEquals(1, waitNotifications(c.getId(), "SEAT_OPENED", 1));
        var url = jdbc.queryForObject("select url from notification where receiver_id=? and type='SEAT_OPENED'", String.class, c.getId());
        assertEquals("/matching?tab=announcement&post=" + p.getId(), url);
        Thread.sleep(300);
        assertEquals(0, notifications(d.getId(), "SEAT_OPENED"), "구독을 끈 사람");
        assertEquals(0, notifications(j.getId(), "SEAT_OPENED"), "참여자");
        assertEquals(0, notifications(a.getId(), "SEAT_OPENED"), "작성자");
        // 자동 참여 없음
        assertEquals(2, participationRows(p.getId()));

        // 10분 안에 다시 자리가 나도 한 번만
        participate(b, p.getId()).andExpect(status().isOk());
        leave(b, p.getId()).andExpect(status().isNoContent());
        Thread.sleep(500);
        assertEquals(1, notifications(c.getId(), "SEAT_OPENED"));

        // 10분이 지나면 다시 온다
        jdbc.update("update subscription set notified_at=? where post_id=? and member_id=?",
                LocalDateTime.now().minusMinutes(11), p.getId(), c.getId());
        participate(b, p.getId()).andExpect(status().isOk());
        leave(b, p.getId()).andExpect(status().isNoContent());
        assertEquals(2, waitNotifications(c.getId(), "SEAT_OPENED", 2));
    }

    /** 모집 중 공고의 참여자가 탈퇴하면 탈퇴 정리가 참여 행을 지운다. 직접 나갈 때처럼 구독자에게 빈자리 알림이 간다(#822). */
    @Test
    void withdrawnParticipantFreesSeatAndAlertsSubscriber() throws Exception {
        var a = member("작성"); var b = member("탈퇴할B"); var j = member("J"); var c = member("C");
        var p = recruit(a, 3);
        join(p, b, j);
        subscribe(c, p.getId()).andExpect(status().isOk());

        assertTrue(withdrawalCleanup.run(b.getId()));
        assertEquals(1, participationRows(p.getId()));
        assertEquals(1, waitNotifications(c.getId(), "SEAT_OPENED", 1));
        Thread.sleep(300);
        assertEquals(0, notifications(j.getId(), "SEAT_OPENED"), "참여자");
        assertEquals(0, notifications(a.getId(), "SEAT_OPENED"), "작성자");
    }

    /** 마감된 공고(대기실)에서 한 명이 탈퇴해 빠지면 다시 모집하지 않으므로 알림도 없다. */
    @Test
    void withdrawnMemberOfClosedRoomSendsNoSeatAlert() throws Exception {
        var a = member("작성"); var b = member("탈퇴할B"); var j = member("J"); var c = member("C");
        var p = recruit(a, 3);
        join(p, b, j);
        subscribe(c, p.getId()).andExpect(status().isOk());
        jdbc.update("update post set status='CLOSED', close_reason='MANUAL' where id=?", p.getId());

        assertTrue(withdrawalCleanup.run(b.getId()));
        assertEquals("CLOSED", jdbc.queryForObject("select status from post where id=?", String.class, p.getId()));
        Thread.sleep(800);
        assertEquals(0, notifications(c.getId(), "SEAT_OPENED"));
    }

    @Test
    void reopenedPostAlertsSubscriber() throws Exception {
        var a = member("작성"); var b = member("B"); var c = member("C");
        var p = recruit(a, 1);
        subscribe(c, p.getId()).andExpect(status().isOk());
        participate(b, p.getId()).andExpect(status().isOk()); // 다 차서 CLOSED(FULL)
        assertEquals("CLOSED", jdbc.queryForObject("select status from post where id=?", String.class, p.getId()));
        getPost(c, p.getId()).andExpect(jsonPath("$.data.subscriptionEnded").value(false)); // 다시 열릴 수 있다
        leave(b, p.getId()).andExpect(status().isNoContent()); // 마지막 참여자가 나가 다시 모집
        assertEquals("OPEN", jdbc.queryForObject("select status from post where id=?", String.class, p.getId()));
        assertEquals(1, waitNotifications(c.getId(), "SEAT_OPENED", 1));
    }

    @Test
    void noAlertWhenSeatRefilledBeforeDelivery() throws Exception {
        var a = member("작성"); var b = member("B"); var j = member("J"); var c = member("C");
        var p = recruit(a, 3);
        join(p, b, j);
        subscribe(c, p.getId()).andExpect(status().isOk());
        // 마감된 공고에서 한 명만 빠지면 마감이 유지된다(다시 열리지 않음): 정원보다 적어도 OPEN이 아니면 보내지 않는다
        jdbc.update("update post set status='CLOSED', close_reason='MANUAL' where id=?", p.getId());
        leave(b, p.getId()).andExpect(status().isNoContent());
        Thread.sleep(800);
        assertEquals(0, notifications(c.getId(), "SEAT_OPENED"));
    }

    /** 참여로 꽉 차 마감된 공고(대기실)에서 한 명이 나가면 남은 사람끼리 방을 이어 가고 다시 모집하지 않는다. 알림도 없다(#824). */
    @Test
    void oneLeavingFullRoomKeepsItClosedAndSendsNoAlert() throws Exception {
        var a = member("작성"); var b = member("B"); var j = member("J"); var c = member("C");
        var p = recruit(a, 2);
        subscribe(c, p.getId()).andExpect(status().isOk());
        participate(b, p.getId()).andExpect(status().isOk());
        participate(j, p.getId()).andExpect(status().isOk()); // 다 차서 CLOSED(FULL), 대기실이 꾸려진다
        assertEquals("CLOSED", jdbc.queryForObject("select status from post where id=?", String.class, p.getId()));

        leave(b, p.getId()).andExpect(status().isNoContent());
        assertEquals("CLOSED", jdbc.queryForObject("select status from post where id=?", String.class, p.getId()));
        assertEquals(1, participationRows(p.getId()));
        // 방은 해산하지 않는다(남은 J 와 작성자가 이어 간다)
        org.mockito.Mockito.verify(socket).leaveAnnouncement(p.getId(), b.getId(), false);
        Thread.sleep(800);
        assertEquals(0, notifications(c.getId(), "SEAT_OPENED"));
        // 구독은 살아 있다: 모두 나가 다시 모집하면 그때 알림이 간다
        getPost(c, p.getId()).andExpect(jsonPath("$.data.subscribedByMe").value(true))
                .andExpect(jsonPath("$.data.subscriptionEnded").value(false));
    }

    @Test
    void raisingTargetCountAlertsSubscriber() throws Exception {
        var a = member("작성"); var b = member("B"); var c = member("C");
        var p = recruit(a, 2);
        join(p, b);
        subscribe(c, p.getId()).andExpect(status().isOk());
        mvc.perform(patch("/api/v1/posts/{id}", p.getId()).with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetCount\":3,\"version\":0}")).andExpect(status().isOk());
        assertEquals(1, waitNotifications(c.getId(), "SEAT_OPENED", 1));
    }

    @Test
    void canceledPostShowsEndedSubscriptionAndRejectsNewOnes() throws Exception {
        var a = member("작성"); var c = member("C"); var d = member("D");
        var p = recruit(a, 3);
        subscribe(c, p.getId()).andExpect(status().isOk());
        mvc.perform(post("/api/v1/posts/{id}/cancel", p.getId()).with(as(a))).andExpect(status().isOk());
        getPost(c, p.getId()).andExpect(jsonPath("$.data.status").value("CANCELED"))
                .andExpect(jsonPath("$.data.subscribedByMe").value(true))
                .andExpect(jsonPath("$.data.subscriptionEnded").value(true));
        getPost(d, p.getId()).andExpect(jsonPath("$.data.subscriptionEnded").value(false));
        subscribe(d, p.getId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("모집이 끝난 공고입니다."));
    }

    // ---------- 승인제 ----------

    @Test
    void createWithApprovalFlag() throws Exception {
        var a = member("작성");
        var d = member("바로작성"); // 모집 중인 공고는 한 사람당 1개(#461)
        var when = seoulNow().plusDays(1).format(MIN);
        mvc.perform(post("/api/v1/posts").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetCount\":2,\"meetingAt\":\"" + when + "\",\"location\":\"역삼역\",\"message\":\"승인제\",\"approvalRequired\":true}"))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/v1/posts").with(as(d)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetCount\":2,\"meetingAt\":\"" + when + "\",\"location\":\"역삼역\",\"message\":\"바로\"}"))
                .andExpect(status().isCreated());
        // 같은 사람이 하나 더 올리면 409와 사유 문구(화면이 이 문구로 안내를 고른다)
        mvc.perform(post("/api/v1/posts").with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"targetCount\":2,\"meetingAt\":\"" + when + "\",\"location\":\"역삼역\",\"message\":\"하나 더\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("모집 중인 공고가 이미 있습니다."));
        assertEquals(1, jdbc.queryForObject("select count(*) from post where member_id=? and approval_required=1", Integer.class, a.getId()));
        assertEquals(1, jdbc.queryForObject("select count(*) from post where member_id=? and approval_required=0", Integer.class, d.getId()));
        mvc.perform(get("/api/v1/posts").with(as(a)))
                .andExpect(jsonPath("$.data[?(@.message=='승인제')].approvalRequired").value(true))
                .andExpect(jsonPath("$.data[?(@.message=='바로')].approvalRequired").value(false));
    }

    @Test
    void pendingDoesNotCountApprovedJoinsRejectedCannotRetry() throws Exception {
        var a = member("작성"); var b = member("B"); var c = member("C"); var x = member("남");
        var p = approvalPost(a, 3);
        participate(b, p.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"));
        participate(c, p.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"));
        participate(b, p.getId()).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("이미 신청한 공고입니다."));
        assertEquals(0, participationRows(p.getId()), "신청은 인원에 넣지 않는다");
        assertEquals(2, waitNotifications(a.getId(), "JOIN_REQUESTED", 2));

        getPost(b, p.getId()).andExpect(jsonPath("$.data.myRequest").value("PENDING"))
                .andExpect(jsonPath("$.data.pendingCount").value(0))
                .andExpect(jsonPath("$.data.approvalRequired").value(true));
        getPost(a, p.getId()).andExpect(jsonPath("$.data.pendingCount").value(2));
        mvc.perform(get("/api/v1/posts/{id}/requests", p.getId()).with(as(x))).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/posts/{id}/requests", p.getId()).with(as(a)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].memberId").value(b.getId()))
                .andExpect(jsonPath("$.data[0].name").value("B"));

        long rb = requestId(p.getId(), b), rc = requestId(p.getId(), c);
        decide(x, p.getId(), rb, "approve").andExpect(status().isForbidden());
        decide(a, p.getId(), rb, "approve").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.participants.length()").value(1))
                .andExpect(jsonPath("$.data.pendingCount").value(1));
        decide(a, p.getId(), rb, "approve").andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("이미 처리된 신청입니다."));
        decide(a, p.getId(), rc, "reject").andExpect(status().isOk()).andExpect(jsonPath("$.data.pendingCount").value(0));
        assertEquals(1, participationRows(p.getId()));
        assertEquals(1, waitNotifications(b.getId(), "JOIN_APPROVED", 1));
        assertEquals(1, waitNotifications(c.getId(), "JOIN_REJECTED", 1));

        getPost(b, p.getId()).andExpect(jsonPath("$.data.joinedByMe").value(true))
                .andExpect(jsonPath("$.data.myRequest").doesNotExist());
        getPost(c, p.getId()).andExpect(jsonPath("$.data.myRequest").value("REJECTED"));
        participate(c, p.getId()).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("거절된 신청은 다시 보낼 수 없습니다."));
    }

    @Test
    void withdrawnRequesterCannotBeApproved() throws Exception {
        var a = member("작성"); var b = member("B");
        var p = approvalPost(a, 2);
        participate(b, p.getId()).andExpect(status().isOk());
        jdbc.update("update member set status='WITHDRAWN' where id=?", b.getId());
        decide(a, p.getId(), requestId(p.getId(), b), "approve").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("탈퇴했거나 이용이 정지된 회원의 신청입니다."));
        assertEquals(0, participationRows(p.getId()));
    }

    @Test
    void approvalThatFillsClosesPost() throws Exception {
        var a = member("작성"); var b = member("B"); var c = member("C");
        var p = approvalPost(a, 1);
        participate(b, p.getId()).andExpect(status().isOk());
        participate(c, p.getId()).andExpect(status().isOk());
        decide(a, p.getId(), requestId(p.getId(), b), "approve").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CLOSED"))
                .andExpect(jsonPath("$.data.closeReason").value("FULL"));
        decide(a, p.getId(), requestId(p.getId(), c), "approve").andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("모집 중인 공고만 승인할 수 있습니다."));
        assertEquals(1, participationRows(p.getId()));
    }

    @Test
    void pendingRequesterCanWithdraw() throws Exception {
        var a = member("작성"); var b = member("B");
        var p = approvalPost(a, 2);
        participate(b, p.getId()).andExpect(status().isOk());
        leave(b, p.getId()).andExpect(status().isNoContent());
        assertEquals(0, jdbc.queryForObject("select count(*) from participation_request where post_id=?", Integer.class, p.getId()));
        leave(b, p.getId()).andExpect(status().isNotFound());
        participate(b, p.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING")); // 거둔 뒤에는 다시 신청 가능
    }

    @Test
    void scheduleChangeClearsPendingRequests() throws Exception {
        var a = member("작성"); var b = member("B");
        var p = approvalPost(a, 2);
        participate(b, p.getId()).andExpect(status().isOk());
        mvc.perform(patch("/api/v1/posts/{id}", p.getId()).with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"location\":\"역삼역\",\"version\":0}")).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("select count(*) from participation_request where post_id=?", Integer.class, p.getId()));
        assertEquals(1, waitNotifications(b.getId(), "ANNOUNCEMENT_UPDATED", 1));
    }

    @Test
    void approvedMemberCanRequestAgainAfterLeavingOrScheduleChange() throws Exception {
        var a = member("작성"); var b = member("B");
        var p = approvalPost(a, 3);
        participate(b, p.getId()).andExpect(status().isOk());
        decide(a, p.getId(), requestId(p.getId(), b), "approve").andExpect(status().isOk());
        // 승인 뒤 스스로 나감 → 다시 신청하면 새 대기 신청, 작성자에게 다시 알림
        leave(b, p.getId()).andExpect(status().isNoContent());
        participate(b, p.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"));
        getPost(b, p.getId()).andExpect(jsonPath("$.data.myRequest").value("PENDING"));
        Thread.sleep(1000);
        assertEquals(1, notifications(a.getId(), "JOIN_REQUESTED"), "10분 안에 다시 신청하면 작성자 알림은 더 안 간다(목록에는 보임)");
        getPost(a, p.getId()).andExpect(jsonPath("$.data.pendingCount").value(1));
        decide(a, p.getId(), requestId(p.getId(), b), "approve").andExpect(status().isOk());
        assertEquals(2, waitNotifications(b.getId(), "JOIN_APPROVED", 2), "두 번째 승인도 알림");
        // 승인 뒤 장소 변경으로 참여가 풀림 → 다시 신청할 수 있다
        mvc.perform(patch("/api/v1/posts/{id}", p.getId()).with(as(a)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"location\":\"역삼역\",\"version\":0}")).andExpect(status().isOk());
        assertEquals(0, participationRows(p.getId()));
        participate(b, p.getId()).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING"));
        Thread.sleep(1000);
        assertEquals(1, notifications(a.getId(), "JOIN_REQUESTED"));
    }

    @Test
    void repeatedWithdrawAndRequestDoesNotSpamOwner() throws Exception {
        var a = member("작성"); var b = member("B"); var c = member("C");
        var p = approvalPost(a, 2);
        for (int i = 0; i < 5; i++) {
            participate(b, p.getId()).andExpect(status().isOk());
            assertEquals(1, waitNotifications(a.getId(), "JOIN_REQUESTED", 1));
            leave(b, p.getId()).andExpect(status().isNoContent());
        }
        participate(c, p.getId()).andExpect(status().isOk()); // 다른 사람 신청은 따로 알린다
        assertEquals(2, waitNotifications(a.getId(), "JOIN_REQUESTED", 2));
        Thread.sleep(1000);
        assertEquals(2, notifications(a.getId(), "JOIN_REQUESTED"), "같은 사람이 5번 다시 신청해도 1건");
        // 10분이 지나면 다시 알린다
        jdbc.update("update notification set created_at = created_at - interval 11 minute where receiver_id=?", a.getId());
        participate(b, p.getId()).andExpect(status().isOk());
        assertEquals(3, waitNotifications(a.getId(), "JOIN_REQUESTED", 3));
    }

    @Test
    void liveSubscriptionsAreCappedPerMember() throws Exception {
        var a = member("작성"); var c = member("C");
        for (int i = 0; i < 50; i++) subscribe(c, recruit(a, 3).getId()).andExpect(status().isOk());
        subscribe(c, recruit(a, 3).getId()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("빈자리 알림은 50개까지 켤 수 있습니다."));
        // 끝난 공고 구독은 세지 않는다
        jdbc.update("update post set status='CANCELED' where id in (select post_id from subscription where member_id=?) limit 1", c.getId());
        subscribe(c, recruit(a, 3).getId()).andExpect(status().isOk());
    }

    @Test
    void rejectedRequesterCannotSubscribeAndGetsNoSeatAlert() throws Exception {
        var a = member("작성"); var b = member("B"); var c = member("C");
        var p = approvalPost(a, 3);
        subscribe(c, p.getId()).andExpect(status().isOk());
        participate(c, p.getId()).andExpect(status().isOk());
        decide(a, p.getId(), requestId(p.getId(), c), "reject").andExpect(status().isOk());
        subscribe(c, p.getId()).andExpect(status().isConflict()).andExpect(jsonPath("$.message").value("거절된 공고는 알림을 받을 수 없습니다."));
        // 예전 구독 행이 남아 있어도(신청 때 지워졌지만 억지로 넣어 봄) 빈자리 알림은 가지 않는다
        jdbc.update("insert into subscription(member_id, post_id) values (?, ?)", c.getId(), p.getId());
        participate(b, p.getId()).andExpect(status().isOk());
        decide(a, p.getId(), requestId(p.getId(), b), "approve").andExpect(status().isOk());
        leave(b, p.getId()).andExpect(status().isNoContent());
        Thread.sleep(1500);
        assertEquals(0, notifications(c.getId(), "SEAT_OPENED"));
    }

    @Test
    void concurrentSubscribesKeepCapAndNoDuplicates() throws Exception {
        var a = member("작성"); var c = member("C");
        var ids = new ArrayList<Long>();
        for (int i = 0; i < 60; i++) ids.add(recruit(a, 3).getId());
        var pool = Executors.newFixedThreadPool(20);
        try {
            var go = new CountDownLatch(1);
            List<Future<Integer>> fs = new ArrayList<>();
            for (long id : ids) fs.add(pool.submit(() -> { go.await(); return subscribe(c, id).andReturn().getResponse().getStatus(); }));
            go.countDown();
            for (var f : fs) assertTrue(List.of(200, 409).contains(f.get()), "200 또는 409만");
            assertEquals(50, jdbc.queryForObject("select count(*) from subscription where member_id=?", Integer.class, c.getId()), "동시에 눌러도 상한 50");

            var d = member("D"); var p = recruit(a, 3);
            var go2 = new CountDownLatch(1);
            List<Future<Integer>> same = new ArrayList<>();
            for (int i = 0; i < 20; i++) same.add(pool.submit(() -> { go2.await(); return subscribe(d, p.getId()).andReturn().getResponse().getStatus(); }));
            go2.countDown();
            List<Integer> codes = new ArrayList<>();
            for (var f : same) codes.add(f.get());
            assertEquals(1, codes.stream().filter(x -> x == 200).count(), "같은 공고 동시 구독은 한 번만 성공");
            assertEquals(19, codes.stream().filter(x -> x == 409).count(), "나머지는 409(500 없음)");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void concurrentApprovalsNeverExceedCapacity() throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 10; round++) {
                var a = member("작성" + round); var b = member("B" + round); var c = member("C" + round);
                var p = approvalPost(a, 1);
                participate(b, p.getId()).andExpect(status().isOk());
                participate(c, p.getId()).andExpect(status().isOk());
                long rb = requestId(p.getId(), b), rc = requestId(p.getId(), c);
                var go = new CountDownLatch(1);
                List<Callable<Integer>> tasks = List.of(
                        () -> { go.await(); return decide(a, p.getId(), rb, "approve").andReturn().getResponse().getStatus(); },
                        () -> { go.await(); return decide(a, p.getId(), rc, "approve").andReturn().getResponse().getStatus(); });
                List<Future<Integer>> futures = new ArrayList<>();
                for (var t : tasks) futures.add(pool.submit(t));
                go.countDown();
                List<Integer> codes = new ArrayList<>();
                for (var f : futures) codes.add(f.get());
                codes.sort(Integer::compareTo);
                assertEquals(List.of(200, 409), codes, "round " + round);
                assertEquals(1, participationRows(p.getId()), "round " + round);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void approvalRacesWithCancel() throws Exception {
        // 승인과 작성자 취소가 동시에 와도 취소된 공고에 참여 행이 남지 않는다
        var pool = Executors.newFixedThreadPool(2);
        try {
            for (int round = 0; round < 10; round++) {
                var a = member("작성" + round); var b = member("B" + round);
                var p = approvalPost(a, 2);
                participate(b, p.getId()).andExpect(status().isOk());
                long rb = requestId(p.getId(), b);
                var go = new CountDownLatch(1);
                var f1 = pool.submit(() -> { go.await(); return decide(a, p.getId(), rb, "approve").andReturn().getResponse().getStatus(); });
                var f2 = pool.submit(() -> { go.await(); return mvc.perform(post("/api/v1/posts/{id}/cancel", p.getId()).with(as(a))).andReturn().getResponse().getStatus(); });
                go.countDown();
                int approve = f1.get(), cancel = f2.get();
                assertEquals(200, cancel, "round " + round);
                assertEquals("CANCELED", jdbc.queryForObject("select status from post where id=?", String.class, p.getId()));
                // 승인이 먼저면 참여 1(취소 알림 대상), 취소가 먼저면 승인 409에 참여 0
                if (approve == 200) assertEquals(1, participationRows(p.getId()));
                else { assertEquals(409, approve); assertEquals(0, participationRows(p.getId())); }
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
