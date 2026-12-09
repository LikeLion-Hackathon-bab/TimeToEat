package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.entity.RefreshToken;
import com.example.timetoeat.domain.member.repository.RefreshTokenRepository;
import com.example.timetoeat.domain.member.service.MemberWithdrawalService;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationEntity;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.plans.meeting.MeetingService;
import com.example.timetoeat.domain.plans.meeting.RoomLeaveService;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.application.port.in.command.CreatePostCommand;
import com.example.timetoeat.domain.post.application.port.in.usecase.PostUseCase;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.auth.jwt.JwtProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Date;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.reset;

/**
 * 마지막 참여자 나가기와 작성자 쪽 요청(탈퇴, 새 공고 작성, 확정 결과)이 겹칠 때 잠금 순서.
 *
 * 탈퇴·공고 작성은 작성자 회원 행을 잡은 뒤 그 회원의 공고를 잠근다. 나가기가 공고를 먼저 잡고 작성자를 기다리면
 * 서로 기다려 교착이 난다. 시험은 작성자 쪽 트랜잭션이 회원 행을 잡은 상태에서 나가기가 잠금을 기다리게 한 뒤,
 * 같은 트랜잭션에서 실제 탈퇴·작성 코드를 부른다.
 */
@AutoConfigureMockMvc
class LeaveLockOrderIT extends QaIntegrationSupport {
    @Autowired ParticipationRepository participations;
    @Autowired RoomLeaveService rooms;
    @Autowired MemberWithdrawalService withdrawal;
    @Autowired PostUseCase postUseCase;
    @Autowired MeetingService meetingService;
    @Autowired TransactionTemplate tx;
    @Autowired JwtProvider jwt;
    @Autowired RefreshTokenRepository sessions;

    @BeforeEach void resetSocket() { reset(socket); }

    private static LocalDateTime seoulNow() { return LocalDateTime.now(ZoneId.of("Asia/Seoul")); }

    /** 마감되어 대기실이 열린 공고. 참여자는 last 한 명이다. 만날 시간은 내일이라 비면 다시 모집할 수 있다. */
    private PostEntity closedWithOneParticipant(MemberEntity owner, MemberEntity last) {
        var p = savePost(owner, 3, Status.CLOSED, LocalDateTime.now().minusMinutes(1), seoulNow().plusDays(1));
        participations.save(new ParticipationEntity(p, last));
        return p;
    }

    private Status statusOf(PostEntity p) { return posts.findById(p.getId()).orElseThrow().getStatus(); }

    /** 나가기를 다른 스레드에서 시작한다. 결과는 Outcome 이름, 409·404 는 그 코드, 그 밖의 실패는 예외로 남긴다. */
    private CompletableFuture<String> leaveAsync(MemberEntity who, PostEntity p) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return rooms.leaveAnnouncement(who.getId(), p.getId()).name();
            } catch (ResponseStatusException e) {
                return String.valueOf(e.getStatusCode().value());
            }
        });
    }

    /**
     * 다른 연결의 쿼리가 행 잠금을 기다리기 시작할 때까지 기다린다. 기본 키로 한 행을 잠그는 쿼리는 기다리는 동안
     * information_schema.innodb_trx 에 보이지 않을 수 있어(state=statistics) processlist 로 본다.
     */
    private void awaitLockWaits(int count) throws InterruptedException {
        long until = System.currentTimeMillis() + 10_000;
        int seen = 0;
        while (System.currentTimeMillis() < until) {
            Integer waiting = jdbc.queryForObject("select count(*) from information_schema.processlist where command = 'Query' "
                    + "and id <> connection_id() and info is not null and info not like '%information_schema%'", Integer.class);
            seen = waiting != null && waiting >= count ? seen + 1 : 0;
            if (seen >= 3) return; // 잠깐 지나가는 쿼리와 구별하려고 세 번 연속 볼 때까지
            Thread.sleep(50);
        }
        fail("잠금을 기다리는 요청이 " + count + "개가 되지 않았다");
    }

    private String recentRefreshToken(MemberEntity m) {
        var tokens = jwt.issueToken(m, new Date());
        sessions.save(RefreshToken.create(m.getId(), tokens.getRefreshToken(), new Date(System.currentTimeMillis() + 3_600_000)));
        return tokens.getRefreshToken();
    }

    @Test
    void authorWithdrawingWhileLastParticipantLeavesNeitherDeadlocksNorReopens() throws Exception {
        var author = member("탈퇴작성자"); var last = member("마지막");
        var p = closedWithOneParticipant(author, last);
        String refresh = recentRefreshToken(author);

        // 나가기는 탈퇴 트랜잭션이 잡은 회원 행을 기다린다. 탈퇴가 이어서 공고 한마디를 지울 때 나가기가 공고를 잡고 있으면 교착
        var leave = leaveWhileAuthorHolds(author, last, p, () -> withdrawal.withdraw(author.getId(), refresh, true, null));

        String outcome = leave.get(30, TimeUnit.SECONDS);
        // 탈퇴가 먼저 커밋됐으니 공고를 다시 열지 않는다. 탈퇴 정리가 대기실을 먼저 해산했으면 나가기는 404다
        assertTrue(outcome.equals(RoomLeaveService.Outcome.LEFT_AND_DISSOLVED.name()) || outcome.equals("404"), outcome);
        assertNotEquals(Status.OPEN, statusOf(p));
        assertEquals(0, participationRows(p.getId()));
        assertEquals("WITHDRAWN", jdbc.queryForObject("select status from member where id = ?", String.class, author.getId()));
    }

    @Test
    void authorPostingWhileLastParticipantLeavesKeepsOneOpenPost() throws Exception {
        var author = member("새공고작성자"); var last = member("마지막");
        var p = closedWithOneParticipant(author, last);

        // 공고 작성은 회원 행을 잡은 뒤 같은 시간대 검사로 그 회원의 공고를 FOR SHARE 로 읽는다
        var leave = leaveWhileAuthorHolds(author, last, p, () -> postUseCase.create(new MemberId(author.getId()),
                new CreatePostCommand(3, seoulNow().plusHours(5), "역삼역", "저녁 같이")));

        String outcome = leave.get(30, TimeUnit.SECONDS);
        // 새 공고가 먼저 커밋됐으니 마감 공고는 다시 열지 않는다(모집 중 공고는 한 사람당 1개)
        assertEquals(RoomLeaveService.Outcome.LEFT_AND_DISSOLVED.name(), outcome);
        assertEquals(1, jdbc.queryForObject("select count(*) from post where member_id = ? and status = 'OPEN'",
                Integer.class, author.getId()));
    }

    @Test
    void resultConfirmedWhileLeaveWaitsForTheAuthorIsSeenByTheLeave() throws Exception {
        var author = member("확정작성자"); var last = member("마지막");
        var p = closedWithOneParticipant(author, last);

        var confirm = new AtomicReference<CompletableFuture<Void>>();
        // 나가기가 기다리는 사이 Socket 이 식당을 확정한다. 나가기는 잠금을 얻은 뒤 그 확정을 봐야 한다
        // 확정이 끝날 때까지(공고 잠금을 못 얻으면 3초까지) 기다린 뒤 작성자 잠금을 푼다
        var leave = leaveWhileAuthorHolds(author, last, p, () -> {
            confirm.set(CompletableFuture.runAsync(() -> meetingService.record(p.getId(), "김밥천국", null)));
            try {
                confirm.get().get(3, TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // 공고를 나가기가 잡고 있거나 확정이 409 로 끝났다. 아래에서 결과로 판단한다
            }
        });
        String confirmError = null;
        try {
            confirm.get().get(30, TimeUnit.SECONDS);
        } catch (java.util.concurrent.ExecutionException e) {
            confirmError = e.getCause().toString();
        }
        String outcome = leave.get(30, TimeUnit.SECONDS);

        boolean confirmed = jdbc.queryForObject("select count(*) from confirmed_meeting where post_id = ?", Integer.class, p.getId()) > 0;
        if (confirmed) {
            // 확정이 먼저: 나가기는 409, 참여자는 그대로, 공고는 다시 열리지 않는다
            assertEquals("409", outcome);
            assertEquals(1, participationRows(p.getId()));
            assertEquals(Status.CLOSED, statusOf(p));
        } else {
            // 나가기가 먼저: 확정은 다시 모집 중인 공고라 409
            assertNotNull(confirmError);
            assertEquals(RoomLeaveService.Outcome.LEFT_AND_REOPENED.name(), outcome);
        }
    }

    /**
     * 작성자 회원 행을 잡은 트랜잭션(탈퇴·공고 작성의 첫 단계) 안에서 나가기를 시작한다.
     * 나가기가 잠금을 기다리기 시작하면 같은 트랜잭션에서 work 를 하고 커밋한다. 나가기 결과를 돌려준다.
     */
    private CompletableFuture<String> leaveWhileAuthorHolds(MemberEntity author, MemberEntity last, PostEntity p, Runnable work) {
        return tx.execute(s -> {
            jdbc.queryForObject("select id from member where id = ? for update", Long.class, author.getId());
            var leave = leaveAsync(last, p);
            try {
                awaitLockWaits(1);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            work.run();
            return leave;
        });
    }
}
