package com.example.timetoeat.domain.friend.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 친구 요청 한 건. 닫힌 요청도 지우지 않는다(거절 뒤 24시간 재요청 제한에 쓴다).
 * 같은 두 회원 사이 대기 요청은 방향과 상관없이 하나뿐이다. pending_key 는 대기 중일 때만 "작은id:큰id", 닫히면 NULL 이다.
 * NULL 은 유일 검사에서 빠지므로 닫힌 요청은 몇 건이든 남는다. 앱은 두 회원 행을 잠근 뒤 확인하고, 이 유일 키는 마지막 방어다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "friend_request",
        uniqueConstraints = @UniqueConstraint(name = "uk_friend_request_pending", columnNames = "pending_key"),
        indexes = {
                @Index(name = "idx_friend_request_receiver", columnList = "receiver_id, status"),
                @Index(name = "idx_friend_request_requester", columnList = "requester_id, status")
        })
public class FriendRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "requester_id", nullable = false)
    private Long requesterId;

    @Column(name = "receiver_id", nullable = false)
    private Long receiverId;

    @Enumerated(EnumType.STRING)
    @org.hibernate.annotations.JdbcTypeCode(org.hibernate.type.SqlTypes.VARCHAR)
    @Column(name = "status", nullable = false, length = 16)
    private FriendRequestStatus status;

    @Column(name = "pending_key", length = 41)
    private String pendingKey;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Column(name = "responded_at")
    private LocalDateTime respondedAt;

    public FriendRequest(Long requesterId, Long receiverId, LocalDateTime now) {
        this.requesterId = requesterId;
        this.receiverId = receiverId;
        this.status = FriendRequestStatus.PENDING;
        this.pendingKey = pairKey(requesterId, receiverId);
        this.createdAt = now;
    }

    public static String pairKey(Long a, Long b) {
        return Math.min(a, b) + ":" + Math.max(a, b);
    }

    public boolean isPending() { return status == FriendRequestStatus.PENDING; }

    /** 대기 중일 때만 닫는다. 이미 닫혔으면 아무것도 바꾸지 않는다. */
    public void close(FriendRequestStatus to, LocalDateTime now) {
        if (!isPending() || to == FriendRequestStatus.PENDING) return;
        this.status = to;
        this.pendingKey = null;
        this.respondedAt = now;
    }

    /** 이 요청에서 me 의 상대. */
    public Long otherThan(Long me) {
        return requesterId.equals(me) ? receiverId : requesterId;
    }
}
