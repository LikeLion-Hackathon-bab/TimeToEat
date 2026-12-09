package com.example.timetoeat.qa;

import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase;
import com.example.timetoeat.domain.participation.request.JoinRequestService;
import com.example.timetoeat.domain.post.adap.out.persistence.PostEntity;
import com.example.timetoeat.domain.post.application.port.in.command.UpdatePostCommand;
import com.example.timetoeat.domain.post.application.port.in.usecase.EditPostUseCase;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 잠금 순서 규칙(회원 → 공고). 같은 시간대 검사(MealTimeOverlapGuard)는 회원 행을 잡은 뒤 그 회원의 공고를 FOR SHARE 로 읽는다.
 * 공고를 먼저 잡고 회원을 기다리는 흐름이 남아 있으면, A 가 자기 공고 시간을 고치는 순간 A 의 신청 승인이나 A 의 다른 공고 참여가
 * 겹칠 때 교착이 난다. 시험은 A 의 회원 행을 잠시 잡아 두 요청을 모두 기다리게 한 뒤 함께 풀어 준다.
 */
@AutoConfigureMockMvc
class MemberFirstLockOrderIT extends QaIntegrationSupport {
    @Autowired JoinRequestService joinRequests;
    @Autowired ParticipationUseCase participation;
    @Autowired EditPostUseCase edits;
    @Autowired TransactionTemplate tx;

    private static LocalDateTime tomorrowAt(int hour) {
        return LocalDateTime.now(ZoneId.of("Asia/Seoul")).toLocalDate().plusDays(1).atTime(hour, 0);
    }

    private PostEntity recruit(MemberEntity owner, LocalDateTime meetingAt) {
        return savePost(owner, 4, Status.OPEN, LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusHours(2), meetingAt);
    }

    /** 다른 스레드에서 실행한다. 실패하면 예외 이름과 메시지를 결과로 남긴다. */
    private static CompletableFuture<String> async(Supplier<?> work) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                work.get();
                return "OK";
            } catch (RuntimeException e) {
                return e.getClass().getSimpleName() + ": " + e.getMessage();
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

    /** A 의 회원 행을 잡은 채 first, second 를 차례로 시작해 둘 다 기다리게 한 뒤 놓는다. */
    private String[] bothWaitingOn(MemberEntity a, Supplier<?> first, Supplier<?> second) throws Exception {
        var started = tx.execute(s -> {
            jdbc.queryForObject("select id from member where id = ? for update", Long.class, a.getId());
            try {
                var f = async(first);
                awaitLockWaits(1);
                var g = async(second);
                awaitLockWaits(2);
                return new CompletableFuture[]{f, g};
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        return new String[]{(String) started[0].get(30, TimeUnit.SECONDS), (String) started[1].get(30, TimeUnit.SECONDS)};
    }

    private UpdatePostCommand moveTo(LocalDateTime meetingAt) {
        return new UpdatePostCommand(null, meetingAt, null, null, 0L);
    }

    @Test
    void approvingAnApplicantWhileTheyMoveTheirOwnPostDoesNotDeadlock() throws Exception {
        var a = member("신청자"); var host = member("승인제작성자");
        var mine = recruit(a, tomorrowAt(9));
        var approval = recruit(host, tomorrowAt(18));
        jdbc.update("update post set approval_required = true where id = ?", approval.getId());
        jdbc.update("insert into participation_request (post_id, member_id, status, created_at) values (?, ?, 'PENDING', now())",
                approval.getId(), a.getId());
        Long requestId = jdbc.queryForObject("select id from participation_request where post_id = ?", Long.class, approval.getId());

        // 승인이 먼저 기다리고, A 의 공고 시간 수정이 뒤에 기다린다. 옛 순서(공고 → 회원)면 승인이 A 를 얻은 뒤 A 의 공고를 기다려 교착
        String[] results = bothWaitingOn(a,
                () -> joinRequests.approve(host.getId(), approval.getId(), requestId),
                () -> edits.update(new MemberId(a.getId()), new PostId(mine.getId()), moveTo(tomorrowAt(8))));

        assertEquals("OK", results[0], "승인");
        assertEquals("OK", results[1], "시간 수정");
        assertEquals(1, participationRows(approval.getId()));
        assertEquals(tomorrowAt(8), posts.findById(mine.getId()).orElseThrow().getMeetingAt());
    }

    @Test
    void joiningAnotherPostWhileMovingMyOwnPostDoesNotDeadlock() throws Exception {
        var a = member("참여자"); var other = member("다른작성자");
        var mine = recruit(a, tomorrowAt(9));
        var theirs = recruit(other, tomorrowAt(20));

        String[] results = bothWaitingOn(a,
                () -> participation.apply(new MemberId(a.getId()), new PostId(theirs.getId())),
                () -> edits.update(new MemberId(a.getId()), new PostId(mine.getId()), moveTo(tomorrowAt(8))));

        assertEquals("OK", results[0], "참여");
        assertEquals("OK", results[1], "시간 수정");
        assertEquals(1, participationRows(theirs.getId()));
        assertEquals(tomorrowAt(8), posts.findById(mine.getId()).orElseThrow().getMeetingAt());
    }

    @Test
    void approveStillCountsAJoinCommittedWhileItWaited() throws Exception {
        // 신청자 id 를 잠금 전에 같은 트랜잭션에서 읽으면 스냅숏이 일찍 잡혀, 기다리는 사이 들어온 참여를 정원 계산에서 놓친다
        var a = member("늦은신청자"); var host = member("한자리작성자"); var fast = member("먼저참여");
        var approval = savePost(host, 1, Status.OPEN, LocalDateTime.now(ZoneId.of("Asia/Seoul")).plusHours(2), tomorrowAt(18));
        jdbc.update("update post set approval_required = true where id = ?", approval.getId());
        jdbc.update("insert into participation_request (post_id, member_id, status, created_at) values (?, ?, 'PENDING', now())",
                approval.getId(), a.getId());
        Long requestId = jdbc.queryForObject("select id from participation_request where post_id = ?", Long.class, approval.getId());

        var approve = tx.execute(s -> {
            jdbc.queryForObject("select id from member where id = ? for update", Long.class, a.getId());
            var f = async(() -> joinRequests.approve(host.getId(), approval.getId(), requestId));
            try {
                awaitLockWaits(1);
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            // 승인이 기다리는 사이 마지막 자리가 찼다(다른 신청 승인과 같은 결과)
            jdbc.update("insert into participation (post_id, member_id) values (?, ?)", approval.getId(), fast.getId());
            return f;
        });

        String result = approve.get(30, TimeUnit.SECONDS);
        assertTrue(result.contains("마감되었거나 인원이 가득 찬 공고입니다."), result);
        assertEquals(1, participationRows(approval.getId()));
    }
}
