package com.example.timetoeat.domain.notification.service;

import com.example.timetoeat.domain.article.repository.ArticleRepository;
import com.example.timetoeat.domain.challenge.service.ChallengeQueryService;
import com.example.timetoeat.domain.article.repository.ArticleTagRepository;
import com.example.timetoeat.domain.member.entity.MemberEntity;
import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.event.NotificationEvents.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * 기획 문서 §14.2 중 RabbitMQ 이벤트가 없던 11종을 알림으로 만든다(기존 4종은 NotificationEventRecorder).
 * 문구·이동 경로는 기획 문서 §14.2와 같아야 한다.
 * 모든 메서드는 커밋 뒤 알림 전용 스레드에서 불린다(트랜잭션 없음, 각 저장이 자기 트랜잭션).
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class NotificationTriggerRecorder {

    /** 당일 알림: 약속 1시간 전 안쪽. 출발 준비할 시간을 남긴다. */
    static final Duration REMINDER_BEFORE = Duration.ofHours(1);
    /** 전날 알림: 전날 20시부터 보낸다. 22시가 지나면 늦은 밤이라 보내지 않는다(서버가 잠깐 멈춰도 이 안에서 따라잡는다). */
    static final LocalTime DAY_BEFORE_FROM = LocalTime.of(20, 0);
    static final LocalTime DAY_BEFORE_UNTIL = LocalTime.of(22, 0);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("M월 d일 HH:mm");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final int PREVIEW = 40;

    private final NotificationCommandService notifications;
    private final MemberJpaRepository members;
    private final ArticleTagRepository tags;
    private final ArticleRepository articles;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    // 1. 식사 인증에 태그됨. 태그는 대기 상태라 받은 사람이 글에서 수락·거절한다.
    public void onArticleCreated(Long articleId, Long authorId) {
        onTagsAdded(articleId, authorId, tags.findAllTaggedMemberIdsByArticleId(articleId));
    }

    // 1-1. 글 고치기에서 새로 태그됨(#423). 알림 키가 같아 글쓴이가 뺐다 다시 넣어도 한 번만 간다.
    public void onTagsAdded(Long articleId, Long authorId, Collection<Long> taggedIds) {
        String author = nameOf(authorId);
        for (Long tagged : new LinkedHashSet<>(taggedIds)) {
            if (Objects.equals(tagged, authorId)) continue;
            notifications.notify(tagged, NotificationType.POST_TAGGED,
                    "식사 인증에 태그됐어요",
                    author + "님이 함께한 식사에 나를 태그했어요. 수락하면 내 식사 기록에 들어가요.",
                    "/post/" + articleId,
                    "POST_TAGGED:" + articleId + ":" + tagged);
        }
    }

    // 2. 좋아요 등록
    public void onLiked(PostLiked e) {
        if (Objects.equals(e.articleAuthorId(), e.likerId())) return;
        notifications.notify(e.articleAuthorId(), NotificationType.POST_LIKED,
                "좋아요를 받았어요",
                nameOf(e.likerId()) + "님이 내 식사 인증을 좋아해요.",
                "/post/" + e.articleId(),
                "POST_LIKED:" + e.articleId() + ":" + e.likerId()); // 껐다 켜도 한 번만
    }

    // 3·4. 댓글 / 대댓글 등록
    public void onComment(CommentCreated e) {
        String who = nameOf(e.commenterId());
        String text = who + "님: " + preview(e.content());
        String url = "/post/" + e.articleId() + "?comment=" + e.commentId();
        boolean reply = e.parentCommentId() != null;
        if (reply && e.parentAuthorId() != null && !Objects.equals(e.parentAuthorId(), e.commenterId())) {
            notifications.notify(e.parentAuthorId(), NotificationType.REPLY_CREATED,
                    "내 댓글에 답글이 달렸어요", text, url, "REPLY_CREATED:" + e.commentId());
        }
        boolean authorAlreadyToldAsParent = reply && Objects.equals(e.parentAuthorId(), e.articleAuthorId());
        if (!Objects.equals(e.articleAuthorId(), e.commenterId()) && !authorAlreadyToldAsParent) {
            notifications.notify(e.articleAuthorId(), NotificationType.COMMENT_CREATED,
                    "새 댓글이 달렸어요", text, url, "COMMENT_CREATED:" + e.commentId());
        }
    }

    // 5. 밥약 공고 참여
    public void onJoined(AnnouncementJoined e) {
        if (Objects.equals(e.ownerId(), e.joinerId())) return;
        notifications.notify(e.ownerId(), NotificationType.ANNOUNCEMENT_JOINED,
                "내 공고에 새 참여자가 있어요",
                nameOf(e.joinerId()) + "님이 " + place(e.location()) + "공고에 참여했어요. ("
                        + e.currentCount() + "/" + e.targetCount() + "명)",
                "/matching?tab=announcement",
                "ANNOUNCEMENT_JOINED:" + e.postId() + ":" + e.expiredAt() + ":" + e.joinerId());
    }

    // 5-1. 참여한 공고의 시간·장소가 바뀜: 참여가 풀렸으니 다시 참여하라고 알린다(E2E-11)
    public void onAnnouncementUpdated(AnnouncementUpdated e) {
        String owner = nameOf(e.ownerId());
        for (Long r : new LinkedHashSet<>(e.released())) {
            if (Objects.equals(r, e.ownerId())) continue;
            notifications.notify(r, NotificationType.ANNOUNCEMENT_UPDATED,
                    "참여한 공고가 바뀌었어요",
                    owner + "님이 " + place(e.location()) + "공고의 시간이나 장소를 바꿨어요. 바뀐 내용을 보고 다시 참여해 주세요.",
                    "/matching?tab=announcement",
                    "ANNOUNCEMENT_UPDATED:" + e.postId() + ":" + e.version() + ":" + r);
        }
    }

    // 5-2. 참여한 공고가 취소됨(E2E-11)
    public void onAnnouncementCanceled(AnnouncementCanceled e) {
        String owner = nameOf(e.ownerId());
        for (Long r : new LinkedHashSet<>(e.participants())) {
            if (Objects.equals(r, e.ownerId())) continue;
            notifications.notify(r, NotificationType.ANNOUNCEMENT_CANCELED,
                    "참여한 공고가 취소됐어요",
                    owner + "님이 " + place(e.location()) + "공고를 취소했어요.",
                    "/matching?tab=announcement",
                    "ANNOUNCEMENT_CANCELED:" + e.postId() + ":" + r);
        }
    }

    // 9. 약속 조율 진행: 대기실에 누가 들어오면 같은 방의 다른 사람에게 회차당 한 번
    public void onRoomEntered(RoomEntered e) {
        String who = nameOf(e.enteredBy());
        if (e.kind() == RoomKind.ANNOUNCEMENT) {
            var post = jdbc.queryForList("select member_id, location, expired_at from post where id=?", e.roomId());
            if (post.isEmpty()) return;
            var row = post.get(0);
            String round = String.valueOf(toLocal(row.get("expired_at")));
            for (Long r : announcementMembers(e.roomId(), ((Number) row.get("member_id")).longValue())) {
                if (Objects.equals(r, e.enteredBy())) continue;
                notifications.notify(r, NotificationType.MEETING_COORDINATING,
                        "약속 조율이 시작됐어요",
                        who + "님이 " + place((String) row.get("location")) + "밥약 대기실에 들어왔어요.",
                        "/announcement/waiting/" + e.roomId(),
                        "MEETING_COORDINATING:A:" + e.roomId() + ":" + round + ":" + r);
            }
        } else if (e.kind() == RoomKind.INVITATION_GROUP) {
            for (Long r : groupMembers(e.roomId())) {
                if (Objects.equals(r, e.enteredBy())) continue;
                notifications.notify(r, NotificationType.MEETING_COORDINATING,
                        "약속 조율이 시작됐어요",
                        who + "님이 그룹 초대 대기실에 들어왔어요.",
                        "/invitation/waiting/g" + e.roomId(),
                        "MEETING_COORDINATING:G:" + e.roomId() + ":" + r);
            }
        } else {
            for (Long r : invitationMembers(e.roomId())) {
                if (Objects.equals(r, e.enteredBy())) continue;
                notifications.notify(r, NotificationType.MEETING_COORDINATING,
                        "약속 조율이 시작됐어요",
                        who + "님이 초대 대기실에 들어왔어요.",
                        "/invitation/waiting/" + e.roomId(),
                        "MEETING_COORDINATING:I:" + e.roomId() + ":" + r);
            }
        }
    }

    // 10. 식사 약속 확정
    public void onConfirmed(MeetingConfirmed e) {
        meeting(e.kind(), e.roomId(), false).ifPresent(m -> {
            for (Long r : m.receivers()) {
                notifications.notify(r, NotificationType.MEETING_CONFIRMED,
                        "식사 약속이 확정됐어요",
                        m.meetingAt().format(WHEN) + " " + m.restaurant() + "에서 만나요.",
                        m.url(),
                        "MEETING_CONFIRMED:" + m.code() + ":" + e.roomId() + ":" + r);
            }
        });
    }

    // 10-1. 확정된 밥약 취소(#331). 취소한 사람을 뺀 참가자에게. 사람마다 한 번.
    public void onCancelled(MeetingCancelled e) {
        meeting(e.kind(), e.roomId(), true).ifPresent(m -> {
            String when = m.meetingAt().format(WHEN) + " " + m.restaurant();
            String body = e.tooFewMembers()
                    ? "참여자가 모두 빠져 " + when + " 약속이 취소됐어요."
                    : nameOf(e.cancelledBy()) + "님이 " + when + " 약속을 취소했어요."
                            + (e.note() == null ? "" : " 이유: " + e.note());
            for (Long r : e.receivers()) {
                if (Objects.equals(r, e.cancelledBy())) continue;
                notifications.notify(r, NotificationType.MEETING_CANCELLED,
                        "식사 약속이 취소됐어요", body, m.url(),
                        "MEETING_CANCELLED:" + m.code() + ":" + e.roomId() + ":" + r);
            }
        });
    }

    // 10-2. 참가자가 확정된 밥약에서 빠짐(#331). 남은 참가자에게. 확정 뒤에는 다시 들어올 수 없어 빠진 사람마다 한 번.
    public void onLeft(MeetingLeft e) {
        meeting(e.kind(), e.roomId(), false).ifPresent(m -> {
            String body = nameOf(e.leftBy()) + "님이 " + m.meetingAt().format(WHEN) + " " + m.restaurant()
                    + " 약속에서 빠졌어요. 지금 " + e.remaining() + "명이에요.";
            for (Long r : e.receivers()) {
                if (Objects.equals(r, e.leftBy())) continue;
                notifications.notify(r, NotificationType.MEETING_LEFT,
                        "참가자가 약속에서 빠졌어요", body, m.url(),
                        "MEETING_LEFT:" + m.code() + ":" + e.roomId() + ":" + e.leftBy() + ":" + r);
            }
        });
    }

    // 10-3. 마감 뒤 대기실에서 참여자가 나감(N-B5). 확정 전이라 남은 사람이 모를 수 있어 알린다.
    // 남은 사람끼리 계속하면 대기실로, 작성자만 남아 다시 모집하거나 대기실이 닫히면 공고 탭으로 보낸다
    public void onRoomLeft(com.example.timetoeat.domain.notification.event.NotificationEvents.RoomLeft e) {
        String who = nameOf(e.leftBy());
        String where = place(e.location());
        String body;
        String url;
        switch (e.outcome()) {
            case "LEFT_AND_REOPENED" -> {
                body = who + "님이 나가 " + where + "공고를 다시 모집해요. 자리가 차면 다시 알려 드려요.";
                url = "/matching?tab=announcement";
            }
            case "LEFT_AND_DISSOLVED" -> {
                body = who + "님이 나가 " + where + "밥약 대기실이 닫혔어요. 만날 시간이 가까워 다시 모집하지 않아요.";
                url = "/matching?tab=announcement";
            }
            default -> {
                body = who + "님이 " + where + "밥약 대기실에서 나갔어요. 남은 " + e.remaining() + "명이서 계속 정해요.";
                url = "/announcement/waiting/" + e.postId();
            }
        }
        for (Long r : new LinkedHashSet<>(e.receivers())) {
            if (Objects.equals(r, e.leftBy())) continue;
            notifications.notify(r, NotificationType.MEETING_LEFT, "참가자가 대기실에서 나갔어요", body, url,
                    "ROOM_LEFT:A:" + e.postId() + ":" + e.round() + ":" + e.leftBy() + ":" + r);
        }
    }

    // 11. 식사 약속 시간 도래: 만남 1시간 전 안쪽(아직 안 지남)의 확정 약속. 스케줄러가 1분마다 부른다.
    // 취소된 약속은 빼고, 빠진 참가자는 participation 행이 없어 받는 사람에서 빠진다(#331). 발송 때마다 다시 읽으니 따로 지울 예약이 없다.
    // 키에 약속 시각이 들어가 시간이 바뀐 약속은 새로 알리고, 같은 약속은 서버가 여러 번 돌아도 한 번만 간다.
    public int remindUpcoming() {
        LocalDateTime now = LocalDateTime.now(clock);
        int sent = 0;
        for (var target : confirmedBetween(now, now.plus(REMINDER_BEFORE)))
            sent += remind(target.kind(), target.id(), false);
        return sent;
    }

    // 11-1. 전날 알림: 20~22시에 다음 날 확정 약속을 알린다. 스케줄러가 1분마다 부른다.
    public int remindDayBefore() {
        return remindDayBefore(LocalDateTime.now(clock));
    }

    /** now 를 받는 판(시험용). 20~22시가 아니면 아무것도 하지 않는다. */
    public int remindDayBefore(LocalDateTime now) {
        LocalTime t = now.toLocalTime();
        if (t.isBefore(DAY_BEFORE_FROM) || !t.isBefore(DAY_BEFORE_UNTIL)) return 0;
        LocalDateTime tomorrow = now.toLocalDate().plusDays(1).atStartOfDay();
        int sent = 0;
        for (var target : confirmedBetween(tomorrow.minusNanos(1000), tomorrow.plusDays(1).minusNanos(1000)))
            sent += remind(target.kind(), target.id(), true);
        return sent;
    }

    private record Target(RoomKind kind, Long id) {}

    /** status=CONFIRMED 이고 from < meeting_at <= until 인 약속. */
    private List<Target> confirmedBetween(LocalDateTime from, LocalDateTime until) {
        var out = new ArrayList<Target>();
        for (Long id : jdbc.queryForList("select cm.post_id from confirmed_meeting cm join post p on p.id = cm.post_id "
                + "where cm.status = 'CONFIRMED' and p.meeting_at > ? and p.meeting_at <= ?", Long.class, from, until))
            out.add(new Target(RoomKind.ANNOUNCEMENT, id));
        for (Long id : jdbc.queryForList("select invitation_id from confirmed_invitation_meeting "
                + "where status = 'CONFIRMED' and meeting_at > ? and meeting_at <= ?", Long.class, from, until))
            out.add(new Target(RoomKind.INVITATION, id));
        for (Long id : jdbc.queryForList("select group_id from confirmed_invitation_group_meeting "
                + "where status = 'CONFIRMED' and meeting_at > ? and meeting_at <= ?", Long.class, from, until))
            out.add(new Target(RoomKind.INVITATION_GROUP, id));
        return out;
    }

    private int remind(RoomKind kind, Long id, boolean dayBefore) {
        var m = meeting(kind, id, false);
        if (m.isEmpty()) return 0;
        var meeting = m.get();
        String when = meeting.meetingAt().format(HHMM);
        for (Long r : meeting.receivers()) {
            if (dayBefore) {
                notifications.notify(r, NotificationType.MEETING_REMINDER,
                        "내일 식사 약속이 있어요",
                        "내일 " + when + " " + meeting.restaurant() + " 약속이 있어요. 못 가게 되면 미리 알려 주세요.",
                        meeting.url(),
                        "MEETING_REMINDER_D1:" + meeting.code() + ":" + id + ":" + meeting.meetingAt() + ":" + r);
            } else {
                notifications.notify(r, NotificationType.MEETING_REMINDER,
                        "곧 식사 약속이 있어요",
                        when + " " + meeting.restaurant() + " 약속이 1시간 안에 시작돼요.",
                        meeting.url(),
                        "MEETING_REMINDER:" + meeting.code() + ":" + id + ":" + meeting.meetingAt() + ":" + r);
            }
        }
        return meeting.receivers().size();
    }

    // 12. 추천인 관련 활동
    public void onReferral(ReferralRedeemed e) {
        if (Objects.equals(e.inviterId(), e.redeemerId())) return;
        notifications.notify(e.inviterId(), NotificationType.REFERRAL_ACTIVITY,
                "추천한 친구가 밥먹댕에 왔어요",
                nameOf(e.redeemerId()) + "님이 내 추천 코드로 가입했어요."
                        + (e.rewardEligible() ? " 첫 밥 인증을 하면 두 분 모두 쿠폰을 받아요." : ""),
                "/profile",
                "REFERRAL_ACTIVITY:" + e.referralCodeId());
    }

    // 친구 요청 받음(#352). 취소 뒤 다시 보내도 하루에 한 번만 알린다
    public void onFriendRequested(FriendRequested e) {
        notifications.notify(e.receiverId(), NotificationType.FRIEND_REQUEST_RECEIVED,
                "친구 요청이 왔어요",
                nameOf(e.requesterId()) + "님이 친구 요청을 보냈어요.",
                "/friends/requests",
                "FRIEND_REQUEST_RECEIVED:" + e.requesterId() + ":" + e.receiverId() + ":" + LocalDate.now(clock));
    }

    // 친구 요청 수락됨(#352). 거절·취소는 알리지 않는다
    public void onFriendAccepted(FriendRequestAccepted e) {
        notifications.notify(e.requesterId(), NotificationType.FRIEND_REQUEST_ACCEPTED,
                "친구가 됐어요",
                nameOf(e.receiverId()) + "님이 친구 요청을 수락했어요.",
                "/friend-profile?memberId=" + e.receiverId(),
                "FRIEND_REQUEST_ACCEPTED:" + e.requestId());
    }

    // 운영자가 내 글·댓글을 숨김·복구(E-05). 사유는 신고 종류만 알린다(관리자 메모·신고한 사람은 빼서 보복을 막는다).
    // 숨김 알림은 이의 제기(문의하기, 내용 미리 채움)로 이끈다. 복구 알림은 글로 이끈다.
    public void onContentModerated(ContentModerated e) {
        String what = e.comment() ? "댓글" : "글";
        if (e.hidden()) {
            notifications.notify(e.authorId(), NotificationType.CONTENT_HIDDEN,
                    "내 " + what + "이 운영정책에 따라 숨겨졌어요",
                    "사유: " + moderationReason(e.reason()) + ". 다른 사람에게 보이지 않아요. 잘못된 조치라면 눌러서 이의를 알려 주세요.",
                    "/settings/inquiries/new?appeal=" + (e.comment() ? "comment" : "article") + "-" + e.targetId(),
                    "CONTENT_HIDDEN:" + e.actionId());
        } else {
            notifications.notify(e.authorId(), NotificationType.CONTENT_RESTORED,
                    "내 " + what + "이 다시 보여요",
                    "운영자가 다시 확인하고 숨김을 풀었어요.",
                    "/post/" + e.articleId() + (e.comment() ? "?comment=" + e.targetId() : ""),
                    "CONTENT_RESTORED:" + e.actionId());
        }
    }

    static String moderationReason(com.example.timetoeat.domain.report.entity.ReportReason reason) {
        if (reason == null) return "운영정책 위반";
        return switch (reason) {
            case SPAM -> "스팸·광고";
            case ABUSE -> "욕설·비하·괴롭힘";
            case SEXUAL -> "음란·선정적인 내용";
            case FRAUD -> "사기·거래 유도";
            case PRIVACY -> "개인정보 노출";
            default -> "운영정책 위반";
        };
    }

    // 13. 챌린지 달성: 게시글을 올린 뒤 연속 일수가 7의 배수가 된 날, 말일에 그 달을 다 채운 날
    public void onChallengeProgress(Long memberId) {
        LocalDate today = LocalDate.now(clock);
        int streak = ChallengeQueryService.streak(ChallengeQueryService.postedDays(articles, memberId, today), today);
        if (streak >= 7 && streak % 7 == 0) {
            notifications.notify(memberId, NotificationType.CHALLENGE_ACHIEVED,
                    "주간 챌린지를 달성했어요",
                    "7일 연속 식사 인증 완료! 보상 쿠폰을 받아 보세요.",
                    "/challenge",
                    "CHALLENGE_ACHIEVED:WEEK:" + memberId + ":" + today);
        }
        YearMonth ym = YearMonth.from(today);
        if (today.getDayOfMonth() == ym.lengthOfMonth() && streak >= ym.lengthOfMonth()) {
            notifications.notify(memberId, NotificationType.CHALLENGE_ACHIEVED,
                    "월간 챌린지를 달성했어요",
                    "이번 달 매일 식사 인증 완료! 보상 쿠폰을 받아 보세요.",
                    "/challenge",
                    "CHALLENGE_ACHIEVED:MONTH:" + memberId + ":" + ym);
        }
    }

    // 14. 쿠폰 보상 지급
    public void onCoupon(CouponIssued e) {
        notifications.notify(e.memberId(), NotificationType.COUPON_ISSUED,
                "쿠폰이 도착했어요",
                e.title() + " 쿠폰이 쿠폰함에 들어왔어요.",
                "/coupon",
                "COUPON_ISSUED:" + e.memberId() + ":" + e.couponId());
    }

    // ---- helpers

    private record Meeting(String code, LocalDateTime meetingAt, String restaurant, String url, List<Long> receivers) {}

    /**
     * 확정 약속 정보. includeCancelled=false 면 취소된 약속은 비어 있다(#331): 알림은 커밋 뒤 다른 스레드에서 만들어져
     * 그 사이 취소될 수 있으니 확정·리마인더·빠짐 알림은 보낼 때 상태를 다시 본다. 취소 알림만 취소된 약속을 읽는다.
     */
    private Optional<Meeting> meeting(RoomKind kind, Long id, boolean includeCancelled) {
        String onlyConfirmed = includeCancelled ? "" : " and status = 'CONFIRMED'";
        if (kind == RoomKind.ANNOUNCEMENT) {
            var rows = jdbc.queryForList("select p.member_id, p.meeting_at, cm.restaurant from confirmed_meeting cm "
                    + "join post p on p.id = cm.post_id where cm.post_id=?" + onlyConfirmed.replace("status", "cm.status"), id);
            if (rows.isEmpty()) return Optional.empty();
            var row = rows.get(0);
            return Optional.of(new Meeting("A", toLocal(row.get("meeting_at")), (String) row.get("restaurant"),
                    "/meeting?type=ANNOUNCEMENT&id=" + id,
                    announcementMembers(id, ((Number) row.get("member_id")).longValue())));
        }
        if (kind == RoomKind.INVITATION_GROUP) {
            var rows = jdbc.queryForList("select meeting_at, restaurant from confirmed_invitation_group_meeting where group_id=?" + onlyConfirmed, id);
            if (rows.isEmpty()) return Optional.empty();
            var row = rows.get(0);
            return Optional.of(new Meeting("G", toLocal(row.get("meeting_at")), (String) row.get("restaurant"),
                    "/meeting?type=INVITATION_GROUP&id=" + id, groupMembers(id)));
        }
                var rows = jdbc.queryForList("select meeting_at, restaurant from confirmed_invitation_meeting where invitation_id=?" + onlyConfirmed, id);
        if (rows.isEmpty()) return Optional.empty();
        var row = rows.get(0);
        return Optional.of(new Meeting("I", toLocal(row.get("meeting_at")), (String) row.get("restaurant"),
                "/meeting?type=INVITATION&id=" + id, invitationMembers(id)));
    }

    private List<Long> announcementMembers(Long postId, Long ownerId) {
        var set = new LinkedHashSet<Long>();
        set.add(ownerId);
        set.addAll(jdbc.queryForList("select member_id from participation where post_id=? order by id", Long.class, postId));
        return List.copyOf(set);
    }

    private List<Long> invitationMembers(Long invitationId) {
        var rows = jdbc.queryForList("select inviter_id, invitee_id from invitation where id=?", invitationId);
        if (rows.isEmpty()) return List.of();
        var row = rows.get(0);
        return List.of(((Number) row.get("inviter_id")).longValue(), ((Number) row.get("invitee_id")).longValue());
    }

    /** 그룹 대기실 명단: 보낸 사람 + 수락한 사람(#399). */
    private List<Long> groupMembers(Long groupId) {
        var set = new LinkedHashSet<Long>();
        set.addAll(jdbc.queryForList("select inviter_id from invitation_group where id=?", Long.class, groupId));
        if (set.isEmpty()) return List.of();
        set.addAll(jdbc.queryForList("select i.invitee_id from invitation_group_member gm join invitation i on i.id = gm.invitation_id "
                + "where gm.group_id=? and i.status='APPROVED' order by i.id", Long.class, groupId));
        return List.copyOf(set);
    }

    private static LocalDateTime toLocal(Object v) {
        if (v instanceof LocalDateTime l) return l;
        if (v instanceof Timestamp t) return t.toLocalDateTime();
        return v == null ? null : LocalDateTime.parse(v.toString().replace(' ', 'T'));
    }

    private static String place(String location) {
        return location == null || location.isBlank() ? "" : location + " ";
    }

    private static String preview(String content) {
        if (content == null) return "";
        String flat = content.replaceAll("\\s+", " ").trim();
        return flat.length() <= PREVIEW ? flat : flat.substring(0, PREVIEW) + "…";
    }

    private String nameOf(Long memberId) {
        if (memberId == null) return "친구";
        return members.findById(memberId).map(MemberEntity::getUsername).filter(n -> !n.isBlank()).orElse("친구");
    }
}
