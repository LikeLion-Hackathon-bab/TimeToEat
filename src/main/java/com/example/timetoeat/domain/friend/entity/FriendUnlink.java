package com.example.timetoeat.domain.friend.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 끊은 친구 관계. 두 회원 id를 작은 쪽·큰 쪽으로 저장해 한 쌍에 한 행만 생긴다.
 * 친구는 추천 코드 수령 관계라 그 기록은 그대로 두고, 이 표에 있는 쌍을 친구에서 뺀다(FriendDirectory).
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "friend_unlink",
        // 기본 키는 (low, high). 큰 쪽 id로 찾을 때(내가 큰 쪽인 쌍)를 위한 인덱스
        indexes = @Index(name = "idx_friend_unlink_high", columnList = "member_high_id"))
public class FriendUnlink {

    @EmbeddedId
    private Pair id;

    /** 먼저 끊은 회원. 끊긴 쪽이 끊기 전 코드로 혼자 다시 맺지 못하게 쓴다. */
    @Column(name = "unlinked_by", nullable = false)
    private Long unlinkedBy;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    @Getter
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    @Embeddable
    public static class Pair implements Serializable {
        @Column(name = "member_low_id", nullable = false)
        private Long memberLowId;

        @Column(name = "member_high_id", nullable = false)
        private Long memberHighId;

        public Pair(Long a, Long b) {
            this.memberLowId = Math.min(a, b);
            this.memberHighId = Math.max(a, b);
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Pair p && Objects.equals(memberLowId, p.memberLowId) && Objects.equals(memberHighId, p.memberHighId);
        }

        @Override
        public int hashCode() { return Objects.hash(memberLowId, memberHighId); }
    }
}
