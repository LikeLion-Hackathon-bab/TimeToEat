package com.example.timetoeat.domain.member.entity;

import jakarta.persistence.*;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 탈퇴 처리 기록(회원당 1행). 개인정보는 두지 않는다.
 * - reason: 고른 탈퇴 이유(선택, 정해진 코드만). 서비스 개선 통계용.
 * - cleanup_done_at: 공고·대기실·초대 정리가 끝난 시각. 비어 있으면 정리 작업이 다시 시도한다.
 * - kakao_user_id: 카카오 연결 끊기를 마칠 때까지만 둔다. 끊거나 포기하면 지운다.
 * - photos_deleted_at: 올린 사진 원본을 S3 에서 지운 시각(처리방침: 30일 안). 비어 있으면 다시 시도한다.
 */
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Entity
@Table(name = "member_withdrawal")
public class MemberWithdrawal {
    @Id
    @Column(name = "member_id")
    private Long memberId;

    @Column(name = "reason", length = 30)
    private String reason;

    @Column(name = "withdrawn_at", nullable = false)
    private LocalDateTime withdrawnAt;

    @Column(name = "cleanup_done_at")
    private LocalDateTime cleanupDoneAt;

    @Column(name = "cleanup_attempts", nullable = false)
    private int cleanupAttempts;

    @Column(name = "kakao_user_id", length = 64)
    private String kakaoUserId;

    @Column(name = "kakao_attempts", nullable = false)
    private int kakaoAttempts;

    @Column(name = "kakao_unlinked_at")
    private LocalDateTime kakaoUnlinkedAt;

    @Column(name = "photos_deleted_at")
    private LocalDateTime photosDeletedAt;

    @Column(name = "photos_attempts", nullable = false)
    private int photosAttempts;

    public MemberWithdrawal(Long memberId, String reason, LocalDateTime withdrawnAt, String kakaoUserId) {
        this.memberId = memberId;
        this.reason = reason;
        this.withdrawnAt = withdrawnAt;
        this.kakaoUserId = kakaoUserId;
    }

    public void cleanupTried() { this.cleanupAttempts++; }

    public void cleanupDone(LocalDateTime at) { this.cleanupDoneAt = at; }

    public void kakaoTried() { this.kakaoAttempts++; }

    /** 끊었거나(at 있음) 더 시도하지 않기로 함(at 없음). 어느 쪽이든 카카오 회원번호는 지운다. */
    public void kakaoFinished(LocalDateTime unlinkedAt) {
        this.kakaoUnlinkedAt = unlinkedAt;
        this.kakaoUserId = null;
    }

    public void photosTried() { this.photosAttempts++; }

    public void photosDeleted(LocalDateTime at) { this.photosDeletedAt = at; }
}
