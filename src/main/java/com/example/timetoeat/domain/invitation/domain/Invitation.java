package com.example.timetoeat.domain.invitation.domain;

import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;

import java.time.Duration;
import java.time.LocalDateTime;

public record Invitation(
    InvitationId invitationId,
    MemberId inviterId,
    MemberId inviteeId,
    String message,
    InvitationStatus status,
    LocalDateTime createdAt,
    LocalDateTime expiresAt
) {
    /** 받은 사람이 답할 수 있는 시간(#344). 설정값 invitation.response-hours 로 바꾼다. */
    public static final Duration DEFAULT_RESPONSE_TIME = Duration.ofHours(24);

    public Invitation{
        if (inviterId.equals(inviteeId)) {
            throw new IllegalArgumentException("Invitation id is the same");
        }
    }

    /** 마감 열 전의 생성자(시험 코드가 씀). 마감은 만든 시각 + 기본 응답 시간. */
    public Invitation(InvitationId invitationId, MemberId inviterId, MemberId inviteeId, String message,
                      InvitationStatus status, LocalDateTime createdAt) {
        this(invitationId, inviterId, inviteeId, message, status, createdAt,
                createdAt == null ? null : createdAt.plus(DEFAULT_RESPONSE_TIME));
    }

    public static Invitation withoutId(
        MemberId inviterId,
        MemberId inviteeId,
        String message
    ) {
        return withoutId(inviterId, inviteeId, message, LocalDateTime.now(), DEFAULT_RESPONSE_TIME);
    }

    public static Invitation withoutId(
        MemberId inviterId,
        MemberId inviteeId,
        String message,
        LocalDateTime now,
        Duration responseTime
    ) {
        return new Invitation(
                null,
                inviterId,
                inviteeId,
                message,
                InvitationStatus.PENDING,
                now,
                now.plus(responseTime)
        );
    }

    public static Invitation withId(
        InvitationId invitationId,
        MemberId inviterId,
        MemberId inviteeId,
        String message,
        InvitationStatus status,
        LocalDateTime createdAt
    ) {
        return new Invitation(invitationId, inviterId, inviteeId, message, status, createdAt);
    }

    /** 대기 중인데 응답 마감이 지났는가. 스케줄러가 EXPIRED 로 바꾸기 전에도 같게 본다. */
    public boolean isExpiredAt(LocalDateTime now) {
        return status == InvitationStatus.PENDING && expiresAt != null && !now.isBefore(expiresAt);
    }

    /** 화면에 보여 줄 상태. 마감이 지난 대기 중 초대는 EXPIRED. */
    public InvitationStatus effectiveStatus(LocalDateTime now) {
        return isExpiredAt(now) ? InvitationStatus.EXPIRED : status;
    }

    public Invitation accept() {
        return resolve(InvitationStatus.APPROVED);
    }

    public Invitation reject() {
        return resolve(InvitationStatus.REJECTED);
    }

    private Invitation resolve(InvitationStatus next) {
        if (this.status != InvitationStatus.PENDING) {
            throw new IllegalStateException("already processed");
        }
        return new Invitation(invitationId, inviterId, inviteeId, message, next, createdAt, expiresAt);
    }
}
