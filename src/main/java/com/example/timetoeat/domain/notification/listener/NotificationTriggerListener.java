package com.example.timetoeat.domain.notification.listener;

import com.example.timetoeat.domain.article.event.ArticleCreatedEvent;
import com.example.timetoeat.domain.notification.event.NotificationEvents.*;
import com.example.timetoeat.domain.notification.service.NotificationTriggerRecorder;
import com.example.timetoeat.domain.notification.service.SeatAlertRecorder;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 발생 트랜잭션이 커밋된 뒤에만 알림을 만든다(롤백되면 알림 없음).
 * 저장·웹 푸시는 알림 전용 스레드에서 한다: 요청 스레드가 FCM 응답을 기다리지 않고,
 * AFTER_COMMIT 시점에 아직 묶여 있는 원래 트랜잭션 자원에 저장이 '참여'만 하고 커밋되지 않는 문제(F81)도 피한다.
 * fallbackExecution: 대기실 입장처럼 트랜잭션 없이 끝나는 곳에서도 바로 실행.
 *
 * 실행기는 빈으로 등록하지 않는다(Executor 빈이 생기면 Spring Boot 기본 applicationTaskExecutor 가 빠진다).
 * 큐가 차면 알림을 버리고 경고만 남긴다(알림은 부가 기능이라 본 요청을 막지 않는다).
 *
 * DB 연결이 잠깐 끊기거나 잠금 대기가 넘치는 일시 오류면 0.5초·2초 뒤 두 번 더 해 본다(#236).
 * 같은 알림은 dedupKey 로 한 번만 생기므로 다시 해도 겹치지 않는다. 그 밖의 오류는 다시 해도 같아서 경고만 남긴다.
 * 서버가 재시작되면 다시 하던 것은 사라진다. 매칭 완료·초대, 약속 확정·취소, 공고 취소처럼 꼭 가야 하는 알림은
 * RabbitMQ(outbox, 리스너 재시도)로 보낸다(약속·공고 취소는 DurableNoticeOutboxBridge, #564).
 */
@Slf4j
@Component
public class NotificationTriggerListener {

    static final long[] RETRY_DELAYS_MS = {500, 2_000};
    static final int THREADS = 4;
    /** 종료 때 남은 알림을 기다리는 시간. 종료 시간 합(ShutdownBudgetTest)에 들어간다. */
    public static final int AWAIT_TERMINATION_SECONDS = 10;

    private final NotificationTriggerRecorder recorder;
    private SeatAlertRecorder seats;
    private final ThreadPoolTaskExecutor executor;
    private final long[] retryDelaysMs;

    @Autowired
    public NotificationTriggerListener(NotificationTriggerRecorder recorder) {
        this(recorder, RETRY_DELAYS_MS);
    }

    NotificationTriggerListener(NotificationTriggerRecorder recorder, long[] retryDelaysMs) {
        this.recorder = recorder;
        this.retryDelaysMs = retryDelaysMs.clone();
        var ex = new ThreadPoolTaskExecutor();
        ex.setThreadNamePrefix("noti-");
        // ThreadPoolExecutor 는 큐가 가득 차야 core 를 넘어 스레드를 늘린다. core 2 / max 4 는 사실상 2개였다(#566).
        // 고정 4개로 두고 쉬면 사라지게 한다. 웹 푸시는 AsyncPushSender 가 따로 보내므로 여기서는 DB 저장만 기다린다.
        ex.setCorePoolSize(THREADS);
        ex.setMaxPoolSize(THREADS);
        ex.setAllowCoreThreadTimeOut(true);
        ex.setQueueCapacity(1000);
        ex.setWaitForTasksToCompleteOnShutdown(true);
        ex.setAwaitTerminationSeconds(AWAIT_TERMINATION_SECONDS);
        ex.setRejectedExecutionHandler((r, pool) -> log.warn("notification dropped: queue full"));
        ex.initialize();
        this.executor = ex;
    }

    /** 빈자리·참가 신청 알림(E2E-12). 생성자를 바꾸지 않으려고 따로 받는다(시험이 생성자를 직접 쓴다). */
    @Autowired(required = false)
    void setSeatAlertRecorder(SeatAlertRecorder seats) {
        this.seats = seats;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(SeatOpened e) { if (seats != null) later("seat-opened", () -> seats.onSeatOpened(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(JoinRequested e) { if (seats != null) later("join-requested", () -> seats.onJoinRequested(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(JoinDecided e) { if (seats != null) later("join-decided", () -> seats.onJoinDecided(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(JoinClosed e) { if (seats != null) later("join-closed", () -> seats.onJoinClosed(e)); }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
    }

    private void later(String what, Runnable task) {
        executor.execute(() -> runWithRetry(what, task));
    }

    private void runWithRetry(String what, Runnable task) {
        for (int attempt = 0; ; attempt++) {
            try {
                task.run();
                return;
            } catch (RuntimeException ex) {
                if (attempt >= retryDelaysMs.length || !TransientDbFailure.is(ex)) {
                    log.warn("notification trigger failed what={} attempts={} msg={}", what, attempt + 1, ex.getMessage());
                    return;
                }
                log.info("notification trigger retry what={} in {}ms msg={}", what, retryDelaysMs[attempt], ex.getMessage());
                try {
                    Thread.sleep(retryDelaysMs[attempt]);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    log.warn("notification trigger interrupted what={}", what);
                    return;
                }
            }
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(ArticleCreatedEvent e) {
        later("article-created", () -> {
            recorder.onArticleCreated(e.getArticleId(), e.getAuthorId());
            recorder.onChallengeProgress(e.getAuthorId());
        });
    }

    // 챌린지는 식사로 확인된 글만 센다. 사진 인식이 끝나거나 메뉴를 고른 뒤 달성 여부를 다시 본다(E-04).
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(com.example.timetoeat.domain.article.event.MealVerifiedEvent e) {
        later("meal-verified", () -> recorder.onChallengeProgress(e.authorId()));
    }

    // 글 고치기에서 새로 태그한 사람에게 태그 요청 알림(#423). 글 작성 때와 같은 알림이라 같은 사람에게 두 번 가지 않는다.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(com.example.timetoeat.domain.article.event.ArticleEditedEvent e) {
        if (e.addedTagIds().isEmpty()) return;
        later("article-edited-tags", () -> recorder.onTagsAdded(e.articleId(), e.authorId(), e.addedTagIds()));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(PostLiked e) { later("post-liked", () -> recorder.onLiked(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(CommentCreated e) { later("comment-created", () -> recorder.onComment(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(AnnouncementJoined e) { later("announcement-joined", () -> recorder.onJoined(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(AnnouncementUpdated e) { later("announcement-updated", () -> recorder.onAnnouncementUpdated(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(RoomEntered e) { later("room-entered", () -> recorder.onRoomEntered(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(MeetingLeft e) { later("meeting-left", () -> recorder.onLeft(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(com.example.timetoeat.domain.notification.event.NotificationEvents.RoomLeft e) {
        later("room-left", () -> recorder.onRoomLeft(e));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(ReferralRedeemed e) { later("referral", () -> recorder.onReferral(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(CouponIssued e) { later("coupon", () -> recorder.onCoupon(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(ContentModerated e) { later("content-moderated", () -> recorder.onContentModerated(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(com.example.timetoeat.domain.notification.event.NotificationEvents.MemberReactivated e) {
        later("member-reactivated", () -> recorder.onMemberReactivated(e));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(com.example.timetoeat.domain.notification.event.NotificationEvents.InquiryAnswered e) {
        later("inquiry-answered", () -> recorder.onInquiryAnswered(e));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(FriendRequested e) { later("friend-requested", () -> recorder.onFriendRequested(e)); }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void on(FriendRequestAccepted e) { later("friend-accepted", () -> recorder.onFriendAccepted(e)); }
}
