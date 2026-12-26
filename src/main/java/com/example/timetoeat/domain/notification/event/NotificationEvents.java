package com.example.timetoeat.domain.notification.event;

import com.example.timetoeat.global.util.DomainEvent;
import com.fasterxml.jackson.annotation.JsonIgnore;

import java.time.LocalDateTime;

/**
 * 알림(기획 문서 §14.2)을 만들 계기가 되는 사건들. 발생한 쪽 서비스가 트랜잭션 안에서 publishEvent 하고,
 * {@link com.example.timetoeat.domain.notification.listener.NotificationTriggerListener} 가 커밋 뒤에만 알림으로 바꾼다.
 * 엔티티 대신 id·값만 담는다(커밋 뒤 다른 스레드에서 읽으므로 지연 로딩 프록시를 넘기지 않는다).
 *
 * 꼭 가야 하는 알림({@link DurableNotice})은 domain_event_outbox 를 거쳐 RabbitMQ(notification-queue)로 간다
 * (#564, DurableNoticeOutboxBridge).
 * 이 레코드들의 필드 이름·타입이 곧 메시지 형식이다. 바꾸면 배포가 겹치는 동안 옛 서버가 못 읽으니 필드를 더하기만 한다.
 */
public final class NotificationEvents {

    private NotificationEvents() {}

    /** 좋아요가 새로 켜짐(취소·중복 클릭은 발행하지 않음). */
    public record PostLiked(Long articleId, Long articleAuthorId, Long likerId) {}

    /** 댓글·대댓글 저장. parentCommentId 가 있으면 대댓글. */
    public record CommentCreated(Long articleId, Long articleAuthorId, Long commentId, Long commenterId,
                                 Long parentCommentId, Long parentAuthorId, String content) {}

    /** 공고 참여 성공. expiredAt 은 모집 회차 구분용(재모집하면 바뀐다). */
    public record AnnouncementJoined(Long postId, Long ownerId, Long joinerId, String location,
                                     int currentCount, int targetCount, LocalDateTime expiredAt) {}

    /**
     * 작성자가 공고의 시간·장소를 바꿔 참여자의 참여가 풀림. released 는 풀린 참여자 id.
     * version 은 바뀐 뒤 공고 버전(같은 수정 알림 중복 방지 키).
     */
    public record AnnouncementUpdated(Long postId, Long ownerId, java.util.List<Long> released, String location, long version) {}

    /**
     * 서버가 죽어도 사라지면 안 되는 알림 사건(#564). domain_event_outbox 를 거쳐 notification-queue 로 간다.
     * 라우팅 키는 notice.event.* 이고 notification-queue 에만 묶인다(matching-queue 는 받지 않는다).
     */
    public sealed interface DurableNotice extends DomainEvent permits MeetingConfirmed, MeetingCancelled, AnnouncementCanceled {
        String ROUTING_PREFIX = "notice.event.";
    }

    /** 작성자가 공고를 취소함. participants 는 취소 순간 참여자 id. */
    public record AnnouncementCanceled(Long postId, Long ownerId, java.util.List<Long> participants, String location)
            implements DurableNotice {
        public static final String TYPE_ID = "announcement-canceled";
        @JsonIgnore @Override public String getRoutingKey() { return ROUTING_PREFIX + TYPE_ID; }
    }

    /**
     * 모집 중 공고에 자리가 다시 생겼을 수 있음(E2E-12). 참여자가 빠짐, 마감 공고가 다시 열림, 작성자가 인원을 늘리거나
     * 시간·장소를 바꿔 참여가 풀림. 받는 쪽(SeatAlertRecorder)이 커밋 뒤 공고를 다시 읽어 실제로 자리가 있을 때만 구독자에게 알린다.
     */
    public record SeatOpened(Long postId) {}

    /** 승인제 공고에 참가 신청이 들어옴(작성자에게). */
    public record JoinRequested(Long postId, Long requestId, Long ownerId, Long requesterId, String location) {}

    /** 작성자가 신청을 승인(approved=true)하거나 거절함(신청자에게). */
    public record JoinDecided(Long postId, Long requestId, Long requesterId, boolean approved, String location) {}

    /** 모집이 끝나 대기 중이던 신청이 닫힘(신청자에게). 작성자가 마감함(#478) 또는 모집 시간이 끝남(timeUp, #501). */
    public record JoinClosed(Long postId, Long requestId, Long requesterId, String location, boolean timeUp) {
        public JoinClosed(Long postId, Long requestId, Long requesterId, String location) {
            this(postId, requestId, requesterId, location, false);
        }
    }

    public enum RoomKind { ANNOUNCEMENT, INVITATION, INVITATION_GROUP }

    /** 대기실 입장 성공(Socket 방 준비까지 끝남). */
    public record RoomEntered(RoomKind kind, Long roomId, Long enteredBy) {}

    /** Socket 이 확정 결과를 저장함(같은 값 재전송이어도 발행, 중복은 dedup_key 로 막음). */
    public record MeetingConfirmed(RoomKind kind, Long roomId) implements DurableNotice {
        public static final String TYPE_ID = "meeting-confirmed";
        @JsonIgnore @Override public String getRoutingKey() { return ROUTING_PREFIX + TYPE_ID; }
    }

    /**
     * 확정된 밥약이 취소됨(#331). receivers 는 취소 시점의 참가자 중 취소한 사람을 뺀 회원(트랜잭션 안에서 정한다).
     * tooFewMembers: 참여자가 모두 빠져 자동 취소됨(이때 cancelledBy 는 마지막으로 빠진 사람).
     * note: 취소한 사람이 고른 이유 문구(D-12). 없으면 null.
     */
    public record MeetingCancelled(RoomKind kind, Long roomId, Long cancelledBy, boolean tooFewMembers,
                                   java.util.List<Long> receivers, String note) implements DurableNotice {
        public static final String TYPE_ID = "meeting-cancelled";
        @JsonIgnore @Override public String getRoutingKey() { return ROUTING_PREFIX + TYPE_ID; }

        public MeetingCancelled(RoomKind kind, Long roomId, Long cancelledBy, boolean tooFewMembers, java.util.List<Long> receivers) {
            this(kind, roomId, cancelledBy, tooFewMembers, receivers, null);
        }
    }

    /** 참가자가 약속에서 빠짐(#331 공고, #441 그룹 초대). receivers 는 남은 참가자, remaining 은 남은 인원. */
    public record MeetingLeft(RoomKind kind, Long roomId, Long leftBy, int remaining, java.util.List<Long> receivers) {}

    /**
     * 마감 뒤(확정 전) 참여자가 공고 대기실에서 나감(N-B5). receivers 는 남은 사람(작성자 포함, 나간 사람 제외), remaining 은 남은 인원.
     * outcome: LEFT(남은 사람끼리 계속), LEFT_AND_REOPENED(작성자만 남아 다시 모집), LEFT_AND_DISSOLVED(대기실 닫힘).
     * round 는 마감 회차(공고 expired_at)라 다시 모집한 뒤 같은 사람이 또 나가도 알림이 간다.
     */
    public record RoomLeft(Long postId, Long leftBy, java.util.List<Long> receivers, int remaining, String outcome,
                           String location, LocalDateTime round) {}

    /** 추천 코드 수령. */
    public record ReferralRedeemed(Long referralCodeId, Long inviterId, Long redeemerId, boolean rewardEligible) {
        public ReferralRedeemed(Long referralCodeId, Long inviterId, Long redeemerId) {
            this(referralCodeId, inviterId, redeemerId, true);
        }
    }

    /**
     * 운영자가 글·댓글을 숨기거나 다시 보이게 함(E-05). 상태가 실제로 바뀐 때만 발행한다.
     * comment 면 댓글, articleId 는 댓글이 달린 글. reason 은 신고로 처리했을 때 신고 사유(직접 조치면 null).
     * actionId 는 감사 기록 id(같은 조치 알림 중복 방지, 다시 숨기면 새 알림).
     */
    public record ContentModerated(boolean comment, Long targetId, Long articleId, Long authorId, boolean hidden,
                                   com.example.timetoeat.domain.report.entity.ReportReason reason, Long actionId) {}

    /** 정지 이의 제기를 받아들여 정지가 풀림. */
    public record MemberReactivated(Long memberId, Long appealId) {}

    /** 운영자가 문의에 처음 답함(#826). 고쳐 쓴 답은 내지 않는다. */
    public record InquiryAnswered(Long memberId, Long inquiryId, String title) {}

    /** 보상 쿠폰 발급. */
    public record CouponIssued(Long memberId, Long couponId, String title) {}

    /** 친구 요청을 새로 보냄(이미 대기 중인 요청을 다시 누른 것은 발행하지 않음). */
    public record FriendRequested(Long requestId, Long requesterId, Long receiverId) {}

    /** 친구 요청 수락. */
    public record FriendRequestAccepted(Long requestId, Long requesterId, Long receiverId) {}
}
