package com.example.timetoeat.qa;

import com.example.timetoeat.domain.participation.application.port.in.usecase.ParticipationUseCase;
import com.example.timetoeat.domain.plans.meeting.RoomLeaveService;
import com.example.timetoeat.domain.post.application.port.in.command.CreatePostCommand;
import com.example.timetoeat.domain.post.application.port.in.usecase.EditPostUseCase;
import com.example.timetoeat.domain.post.application.port.in.usecase.PostUseCase;
import com.example.timetoeat.domain.post.domain.Status;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDateTime;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** #461: 모집 중인 공고는 한 사람당 1개. 끝난 공고(마감·취소·만료)는 세지 않는다. */
class OneOpenPostIT extends QaIntegrationSupport {
    @Autowired PostUseCase postUseCase;
    @Autowired EditPostUseCase editPostUseCase;
    @Autowired ParticipationUseCase participation;
    @Autowired RoomLeaveService roomLeave;

    private CreatePostCommand command(String message) {
        return command(message, 0);
    }

    /** 같은 사람이 여러 공고를 올릴 때는 시간대를 띄운다(같은 시간대 밥약은 하나, N-B1). */
    private CreatePostCommand command(String message, int slot) {
        return new CreatePostCommand(2, LocalDateTime.now().plusDays(1).minusHours(3L * slot), "강남역", message);
    }

    private long openCount(long memberId) {
        return jdbc.queryForObject("select count(*) from post where member_id=? and status='OPEN'", Long.class, memberId);
    }

    private long latestPostId(long memberId) {
        return jdbc.queryForObject("select max(id) from post where member_id=?", Long.class, memberId);
    }

    @Test
    void secondPostWhileRecruitingIsRejected() {
        var owner = member("한공고");
        var me = new MemberId(owner.getId());
        postUseCase.create(me, command("첫 공고"));

        var e = assertThrows(ResponseStatusException.class, () -> postUseCase.create(me, command("두 번째 공고")));
        assertEquals(HttpStatus.CONFLICT, e.getStatusCode());
        assertEquals("모집 중인 공고가 이미 있습니다.", e.getReason());
        assertEquals(1, openCount(owner.getId()));
    }

    @Test
    void endedPostsDoNotBlockANewOne() {
        var owner = member("다시올림");
        var me = new MemberId(owner.getId());

        postUseCase.create(me, command("마감할 공고"));
        long toClose = latestPostId(owner.getId());
        participation.apply(new MemberId(member("참여").getId()), new PostId(toClose)); // 참여자가 있어야 마감된다(#478)
        postUseCase.close(me, new PostId(toClose));
        postUseCase.create(me, command("취소할 공고", 1));
        editPostUseCase.cancel(me, new PostId(latestPostId(owner.getId())));
        // 만료 시각이 지났지만 아직 스케줄러가 돌지 않아 OPEN으로 남은 공고
        savePost(owner, 2, Status.OPEN, LocalDateTime.now().minusMinutes(1), LocalDateTime.now().plusDays(1));

        assertDoesNotThrow(() -> postUseCase.create(me, command("새 공고", 2)));
    }

    @Test
    void otherMembersAreNotAffected() {
        var a = member("가");
        var b = member("나");
        postUseCase.create(new MemberId(a.getId()), command("가의 공고"));
        assertDoesNotThrow(() -> postUseCase.create(new MemberId(b.getId()), command("나의 공고")));
    }

    @Test
    void doubleTapCreatesOnlyOne() throws Exception {
        var owner = member("두번누름");
        var me = new MemberId(owner.getId());
        int tries = 4;
        ExecutorService pool = Executors.newFixedThreadPool(tries);
        CountDownLatch start = new CountDownLatch(1);
        AtomicInteger conflicts = new AtomicInteger();
        try {
            Future<?>[] futures = new Future<?>[tries];
            for (int i = 0; i < tries; i++) {
                int n = i;
                futures[i] = pool.submit(() -> {
                    start.await();
                    try {
                        postUseCase.create(me, command("동시 " + n));
                    } catch (ResponseStatusException e) {
                        if (e.getStatusCode() == HttpStatus.CONFLICT) conflicts.incrementAndGet();
                        else throw e;
                    }
                    return null;
                });
            }
            start.countDown();
            for (Future<?> f : futures) f.get(30, TimeUnit.SECONDS);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, openCount(owner.getId()));
        assertEquals(tries - 1, conflicts.get());
    }

    @Test
    void fullPostIsNotReopenedWhenTheAuthorAlreadyRecruitsAgain() {
        var owner = member("다시모집");
        var joiner = member("나간사람");
        var full = openPost(owner, 1);
        participation.apply(new MemberId(joiner.getId()), new PostId(full.getId()));
        // 다 차서 마감된 사이 다른 시간대에 새 공고를 올렸다
        postUseCase.create(new MemberId(owner.getId()), command("새 공고", 1));

        assertEquals(RoomLeaveService.Outcome.LEFT_AND_DISSOLVED, roomLeave.leaveAnnouncement(joiner.getId(), full.getId()));
        assertEquals(1, openCount(owner.getId()));
        assertNotEquals("OPEN", jdbc.queryForObject("select status from post where id=?", String.class, full.getId()));
    }

    @Test
    void fullPostIsReopenedWhenTheAuthorHasNoOtherOpenPost() {
        var owner = member("혼자모집");
        var joiner = member("나간이");
        var full = openPost(owner, 1);
        participation.apply(new MemberId(joiner.getId()), new PostId(full.getId()));

        assertEquals(RoomLeaveService.Outcome.LEFT_AND_REOPENED, roomLeave.leaveAnnouncement(joiner.getId(), full.getId()));
        assertEquals(1, openCount(owner.getId()));
    }
}
