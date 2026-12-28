package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.event.NotificationEvents.JoinClosed;
import com.example.timetoeat.domain.notification.event.NotificationEvents.JoinDecided;
import com.example.timetoeat.domain.notification.event.NotificationEvents.JoinRequested;
import com.example.timetoeat.domain.notification.event.NotificationEvents.SeatOpened;
import com.example.timetoeat.domain.subscription.adap.out.persistence.SubscriptionRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 빈자리 알림과 승인제 신청 알림(E2E-12). 커밋 뒤 알림 전용 스레드에서 불린다.
 *
 * 빈자리: 공고를 다시 읽어 지금 모집 중(OPEN, 마감 전)이고 자리가 남을 때만 보낸다. 사건이 난 뒤 누가 바로 참여해
 * 다시 찼으면 보내지 않는다. 받는 사람은 구독자 중 작성자·참여자·대기 신청자를 뺀 사람이다.
 * 자동으로 자리를 잡아 주지 않는다(먼저 참여하는 사람이 들어감, 늦게 누르면 지금처럼 409).
 * 같은 공고는 한 사람에게 10분에 한 번까지(SEAT_ALERT_COOLDOWN). 들락날락할 때 알림이 쏟아지지 않게 한다.
 * 차례는 subscription.notified_at 조건부 UPDATE 로 잡아 두 스레드가 동시에 와도 한 번만 보낸다.
 *
 * 빈자리 사건(SeatOpened)을 내는 곳: 모집 중 공고에서 참여자가 나갈 때(RoomLeaveService), 참여자가 탈퇴할 때
 * (WithdrawalActivityCleanup, #822), 작성자가 인원을 늘릴 때(PostEditService), 마감 공고에서 모두 나가 다시 모집할 때.
 * 마감 공고(대기실)에서 한 명만 빠질 때는 내지 않는다. 남은 사람끼리 메뉴·식당을 정하는 중이라 새 사람을 받지 않는다
 * (게임 매칭이 시작된 판에 빈자리를 채우지 않는 것과 같다). 그래서 알림을 보내도 들어올 수 없다.
 */
@Component
@RequiredArgsConstructor
public class SeatAlertRecorder {

    static final Duration SEAT_ALERT_COOLDOWN = Duration.ofMinutes(10);
    static final Duration JOIN_REQUEST_ALERT_COOLDOWN = Duration.ofMinutes(10);

    private final NotificationCommandService notifications;
    private final SubscriptionRepository subscriptions;
    private final MemberNames names;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public void onSeatOpened(SeatOpened e) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select status, expired_at, target_count, member_id, location from post where id=?", e.postId());
        if (rows.isEmpty()) return;
        Map<String, Object> post = rows.get(0);
        LocalDateTime now = LocalDateTime.now(clock);
        LocalDateTime expiredAt = toLocal(post.get("expired_at"));
        if (!"OPEN".equals(String.valueOf(post.get("status"))) || expiredAt == null || !expiredAt.isAfter(now)) return;

        List<Long> joined = jdbc.queryForList("select member_id from participation where post_id=?", Long.class, e.postId());
        int target = ((Number) post.get("target_count")).intValue();
        if (joined.size() >= target) return; // 그사이 다시 찼다

        Set<Long> skip = new HashSet<>(joined);
        long authorId = ((Number) post.get("member_id")).longValue();
        skip.add(authorId);
        // 작성자와 차단 관계(어느 쪽이든)인 구독자에게는 보내지 않는다. 공고 목록·상세에서 서로 숨기므로 알림으로도 알리지 않는다
        skip.addAll(jdbc.queryForList("select blocked_id from member_block where blocker_id=? "
                + "union select blocker_id from member_block where blocked_id=?", Long.class, authorId, authorId));
        skip.addAll(jdbc.queryForList(
                "select member_id from participation_request where post_id=? and status in ('PENDING','REJECTED')", Long.class, e.postId()));
        String place = place((String) post.get("location"));
        // 같은 사건을 다시 돌릴 때(재시도) 알림이 두 번 생기지 않게 하는 키. 초 단위면 1초 안에 난 다른 빈자리 알림을
        // 같은 키로 보고 버려, 차례(notified_at)만 쓰고 알림은 안 갔다. 밀리초로 쓴다.
        long stamp = now.toInstant(ZoneOffset.UTC).toEpochMilli();
        for (Long subscriber : new LinkedHashSet<>(subscriptions.findMemberIdsByPostId(e.postId()))) {
            if (skip.contains(subscriber)) continue;
            if (subscriptions.claimSeatAlert(e.postId(), subscriber, now, now.minus(SEAT_ALERT_COOLDOWN)) != 1) continue;
            notifications.notify(subscriber, NotificationType.SEAT_OPENED,
                    "빈자리가 생겼어요",
                    place + "공고에 자리가 났어요. 먼저 참여하는 사람이 들어가요.",
                    "/matching?tab=announcement&post=" + e.postId(),
                    "SEAT_OPENED:" + e.postId() + ":" + subscriber + ":" + stamp);
        }
    }

    public void onJoinRequested(JoinRequested e) {
        // 거두고 다시 신청하기를 되풀이해 작성자에게 푸시를 쏟지 못하게, 같은 공고·같은 신청자는 10분에 한 번만 알린다.
        // 신청 자체는 받으므로 작성자는 신청 목록에서 볼 수 있다
        Integer recent = jdbc.queryForObject(
                "select count(*) from notification where receiver_id=? and dedup_key like ? and created_at > ?",
                Integer.class, e.ownerId(), "JOIN_REQUESTED:" + e.postId() + ":" + e.requesterId() + ":%",
                LocalDateTime.now(clock).minus(JOIN_REQUEST_ALERT_COOLDOWN));
        if (recent != null && recent > 0) return;
        notifications.notify(e.ownerId(), NotificationType.JOIN_REQUESTED,
                "참가 신청이 왔어요",
                names.of(e.requesterId()) + "님이 " + place(e.location()) + "공고에 참가를 신청했어요.",
                "/matching?tab=announcement&requests=" + e.postId(),
                "JOIN_REQUESTED:" + e.postId() + ":" + e.requesterId() + ":" + e.requestId());
    }

    public void onJoinDecided(JoinDecided e) {
        settleJoinRequested(e.postId(), e.requesterId());
        if (e.approved()) {
            notifications.notify(e.requesterId(), NotificationType.JOIN_APPROVED,
                    "참가 신청이 승인됐어요",
                    place(e.location()) + "공고에 참여했어요.",
                    "/matching?tab=announcement&post=" + e.postId(),
                    "JOIN_APPROVED:" + e.requestId());
        } else {
            notifications.notify(e.requesterId(), NotificationType.JOIN_REJECTED,
                    "참가 신청이 거절됐어요",
                    place(e.location()) + "공고 작성자가 이번 신청은 어렵다고 했어요.",
                    "/matching?tab=announcement&post=" + e.postId(),
                    "JOIN_REJECTED:" + e.requestId());
        }
    }

    /**
     * 모집 마감(#478)이나 모집 시간 만료(#501)로 닫힌 신청. 거절과 같은 종류로 두되(알림 설정 묶음도 같다),
     * 작성자가 고른 결과가 아니라는 걸 문구로 알린다.
     */
    public void onJoinClosed(JoinClosed e) {
        settleJoinRequested(e.postId(), e.requesterId());
        notifications.notify(e.requesterId(), NotificationType.JOIN_REJECTED,
                "참가 신청이 마감됐어요",
                place(e.location()) + (e.timeUp()
                        ? "공고 모집 시간이 끝나 신청이 마감됐어요."
                        : "공고 모집이 마감돼 이번 신청은 받지 못했어요."),
                "/matching?tab=announcement",
                "JOIN_REJECTED:" + e.requestId());
    }

    /**
     * 처리가 끝난 신청의 '참가 신청이 왔어요' 알림을 읽음으로 바꾼다(V-05). 승인·거절했거나 마감·만료로 닫힌 신청인데
     * 안 읽은 채 남으면 작성자가 눌러도 할 일이 없다. 같은 신청자가 다시 신청해 생긴 알림까지 같은 공고·신청자 기준으로 정리한다.
     * 다음 신청 알림은 새 신청 id 로 새로 생기므로 막지 않는다.
     */
    private void settleJoinRequested(Long postId, Long requesterId) {
        LocalDateTime now = LocalDateTime.now(clock);
        jdbc.update("update notification set is_read = true, read_at = ? where type = 'JOIN_REQUESTED' and is_read = false "
                        + "and dedup_key like ?",
                now, "JOIN_REQUESTED:" + postId + ":" + requesterId + ":%");
    }

    private static String place(String location) {
        return location == null || location.isBlank() ? "" : location + " ";
    }

    private static LocalDateTime toLocal(Object v) {
        if (v instanceof LocalDateTime l) return l;
        if (v instanceof Timestamp t) return t.toLocalDateTime();
        return v == null ? null : LocalDateTime.parse(v.toString().replace(' ', 'T'));
    }
}
