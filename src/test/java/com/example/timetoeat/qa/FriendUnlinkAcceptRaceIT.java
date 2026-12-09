package com.example.timetoeat.qa;

import com.example.timetoeat.domain.invitation.application.port.in.command.SendInvitationCommand;
import com.example.timetoeat.domain.invitation.application.port.in.usecase.InvitationUseCase;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.auth.dto.Oauth2UserInfo;
import com.example.timetoeat.global.auth.model.CustomOauth2User;
import com.example.timetoeat.global.auth.model.Role;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import javax.sql.DataSource;
import java.sql.Connection;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * 친구 끊기와 초대 수락이 겹칠 때(C-2). 수락은 친구 확인을 스냅숏으로 해서, 확인 뒤에 커밋된 끊기를 못 보고 성공했다.
 * 그러면 "끊기가 먼저 끝났는데 수락도 성공"한 상태가 된다. 이제 둘은 늘 한쪽이 끝난 뒤에 다른 쪽이 끝난다.
 */
class FriendUnlinkAcceptRaceIT extends QaIntegrationSupport {
    @Autowired MockMvc mvc;
    @Autowired InvitationUseCase invitations;
    @Autowired DataSource dataSource;

    private RequestPostProcessor as(long memberId) {
        var user = new CustomOauth2User(Oauth2UserInfo.fromJwt(memberId, "qa", "qa@qa.test", Role.ROLE_MEMBER));
        return authentication(new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    private int waitingOnLocks() {
        return jdbc.queryForObject("select count(*) from performance_schema.data_lock_waits", Integer.class);
    }

    @Test
    void unlinkCommittedAfterAcceptCheckedFriendsNoLongerLetsAcceptWinLater() throws Exception {
        raceWhileAcceptWaits(false);
    }

    /** 차단도 친구 끊기 행을 남긴다. 차단은 두 회원 행을 먼저 잠그므로 수락과 서로 기다리다 교착되지 않는지도 본다. */
    @Test
    void blockDuringAcceptAlsoWaitsAndDoesNotDeadlock() throws Exception {
        raceWhileAcceptWaits(true);
    }

    private void raceWhileAcceptWaits(boolean block) throws Exception {
        var a = member("끊는사람");
        var b = member("받는사람");
        befriend(a, b);
        invitations.sendInvitation(new MemberId(a.getId()), new SendInvitationCommand(new MemberId(b.getId()), "점심"));
        long inv = jdbc.queryForObject("select max(id) from invitation where inviter_id=? and invitee_id=?", Long.class, a.getId(), b.getId());

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection hold = dataSource.getConnection()) {
            // 1) 초대 행을 잡아 수락이 "친구 확인은 끝내고 상태 바꾸기 직전"에서 기다리게 한다
            hold.setAutoCommit(false);
            hold.createStatement().executeQuery("select id from invitation where id = " + inv + " for update").close();
            int before = waitingOnLocks();

            CompletableFuture<Integer> accept = CompletableFuture.supplyAsync(() -> {
                try {
                    return mvc.perform(post("/api/v1/invitations/" + inv + "/accept").with(as(b.getId()))).andReturn().getResponse().getStatus();
                } catch (Exception e) { throw new RuntimeException(e); }
            }, pool);
            for (int i = 0; i < 100 && waitingOnLocks() <= before; i++) Thread.sleep(50);
            assertTrue(waitingOnLocks() > before, "수락이 초대 행에서 기다리는 중");

            // 2) 그 사이 친구 끊기. 예전에는 바로 커밋됐다
            CompletableFuture<Integer> unlink = CompletableFuture.supplyAsync(() -> {
                try {
                    var req = block ? put("/api/v1/blocks/" + b.getId()) : delete("/api/v1/friends/" + b.getId());
                    return mvc.perform(req.with(as(a.getId()))).andReturn().getResponse().getStatus();
                } catch (Exception e) { throw new RuntimeException(e); }
            }, pool);
            Thread.sleep(1_500);
            boolean unlinkFinishedWhileAcceptWaited = unlink.isDone();

            // 3) 초대 행을 놓는다
            hold.rollback();
            int acceptStatus = accept.get(20, TimeUnit.SECONDS);
            int unlinkStatus = unlink.get(20, TimeUnit.SECONDS);
            assertEquals(204, unlinkStatus);
            assertFalse(unlinkFinishedWhileAcceptWaited, "수락이 친구를 확인한 뒤에는 끊기가 수락보다 먼저 끝나면 안 된다");
            String status = jdbc.queryForObject("select status from invitation where id=?", String.class, inv);
            if (acceptStatus == 200) {
                // 수락이 먼저 커밋되고 끊기는 그 뒤에 커밋됐다(위 단언: 수락이 기다리는 동안 끊기는 끝나지 못함).
                // 차단은 그 뒤 대기 중 초대만 취소하므로 수락된 초대는 그대로다
                assertEquals("APPROVED", status);
            } else {
                assertEquals(403, acceptStatus);
                assertEquals("PENDING", status);
            }
            assertEquals(1, jdbc.queryForObject("select count(*) from friend_unlink where member_low_id=? and member_high_id=?",
                    Integer.class, Math.min(a.getId(), b.getId()), Math.max(a.getId(), b.getId())));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void unlinkFirstThenAcceptIsStillRefused() throws Exception {
        var a = member("먼저끊음");
        var b = member("늦게수락");
        befriend(a, b);
        invitations.sendInvitation(new MemberId(a.getId()), new SendInvitationCommand(new MemberId(b.getId()), "저녁"));
        long inv = jdbc.queryForObject("select max(id) from invitation where inviter_id=? and invitee_id=?", Long.class, a.getId(), b.getId());
        assertEquals(204, mvc.perform(delete("/api/v1/friends/" + a.getId()).with(as(b.getId()))).andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(post("/api/v1/invitations/" + inv + "/accept").with(as(b.getId()))).andReturn().getResponse().getStatus());
        assertEquals("PENDING", jdbc.queryForObject("select status from invitation where id=?", String.class, inv));
    }
}
