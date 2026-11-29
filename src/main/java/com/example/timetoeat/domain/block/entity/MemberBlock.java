package com.example.timetoeat.domain.block.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.LocalDateTime;
import java.util.Objects;

/**
 * 회원 차단 한 건. blocker가 blocked를 차단했다. 한 쌍에 한 행(PK 두 열).
 * 차단은 한쪽이 했어도 양쪽 모두에 적용한다(서로 친구 목록·피드·댓글에서 빠짐).
 * 스키마: db/report_block.sql
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@IdClass(MemberBlock.Key.class)
@Table(name = "member_block", indexes = @Index(name = "idx_member_block_blocked", columnList = "blocked_id"))
public class MemberBlock {

    @Id
    @Column(name = "blocker_id", nullable = false)
    private Long blockerId;

    @Id
    @Column(name = "blocked_id", nullable = false)
    private Long blockedId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    public MemberBlock(Long blockerId, Long blockedId, LocalDateTime createdAt) {
        this.blockerId = blockerId;
        this.blockedId = blockedId;
        this.createdAt = createdAt;
    }

    @Getter
    @NoArgsConstructor
    public static class Key implements Serializable {
        private Long blockerId;
        private Long blockedId;

        public Key(Long blockerId, Long blockedId) {
            this.blockerId = blockerId;
            this.blockedId = blockedId;
        }

        @Override public boolean equals(Object o) {
            return o instanceof Key k && Objects.equals(blockerId, k.blockerId) && Objects.equals(blockedId, k.blockedId);
        }

        @Override public int hashCode() { return Objects.hash(blockerId, blockedId); }
    }
}
