package com.example.timetoeat.domain.post.domain;

import com.example.timetoeat.domain.participation.domain.Participation;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

@AllArgsConstructor
public class Post {
    @Getter private final PostId postId;
    @Getter private final MemberId memberId;
    @Getter private final int targetCount;
    @Getter private final Status status;
    @Getter private final LocalDateTime createdAt;
    @Getter private final LocalDateTime expiredAt;
    @Getter private final LocalDateTime meetingAt;
    @Getter private final String location;
    @Getter private final String message;
    /** 마감 사유. OPEN이면 null. */
    @Getter private final CloseReason closeReason;
    /** 공고 내용 버전. 수정·취소할 때마다 1씩 오른다. 수정 요청의 version 과 다르면 409(다른 곳에서 먼저 고침). */
    @Getter private final long version;

    public static Post withoutId(
            MemberId memberId,
            int targetCount,
            Status status,
            LocalDateTime createdAt,
            LocalDateTime expiredAt,
            LocalDateTime meetingAt,
            String location,
            String message
    ) {
        return new Post(
                null,
                memberId,
                targetCount,
                status,
                createdAt,
                expiredAt,
                meetingAt,
                location,
                message,
                null,
                0L
        );
    }

    public static Post withId(
            PostId id,
            MemberId memberId,
            int targetCount,
            Status status,
            LocalDateTime createdAt,
            LocalDateTime expiredAt,
            LocalDateTime meetingAt,
            String location,
            String message,
            CloseReason closeReason
    ) {
        return new Post(id, memberId, targetCount, status, createdAt, expiredAt, meetingAt, location, message, closeReason, 0L);
    }

    public boolean isOwnedBy(MemberId memberId) {
        if (memberId == null) {
            throw new IllegalStateException("멤버 id가 비어있습니다");
        }
        return this.memberId.equals(memberId);
    }

    public boolean canApply(Participation participation) {
        return this.status == Status.OPEN && !participation.isFull(targetCount);
    }

    /** 수동 마감(MANUAL) 또는 인원 충족(FULL). 시스템 시계로 마감 시각을 적는다. */
    public Post close(CloseReason reason) {
        return close(reason, LocalDateTime.now());
    }

    /**
     * 수동 마감(MANUAL) 또는 인원 충족(FULL). expiredAt 은 기존대로 마감 시각으로 바꾼다(알림 중복 키 등이 의존).
     * 마감 시각은 부르는 쪽이 주입한 Clock 으로 넘긴다(#585).
     */
    public Post close(CloseReason reason, LocalDateTime closedAt) {
        //상태 선검증 이러면 여러 요청이 들어와도 제대로 처리 가능
        if (this.status != Status.OPEN) {
            throw new IllegalStateException("이미 마감된 공고입니다.");
        }
        return new Post(
                this.postId,
                this.memberId,
                this.targetCount,
                Status.CLOSED,
                this.createdAt,
                closedAt,
                this.meetingAt,
                this.location,
                this.message,
                reason,
                this.version
        );
    }

    public Post expire() {
        if (this.status != Status.OPEN) {
            return this;
        }
        return new Post(
                this.postId,
                this.memberId,
                this.targetCount,
                Status.CLOSED,
                this.createdAt,
                this.expiredAt,
                this.meetingAt,
                this.location,
                this.message,
                CloseReason.EXPIRED,
                this.version
        );
    }

    /**
     * 작성자 수정. 모집 마감 시각은 늘리지 않고, 만날 시간이 앞당겨지면 만나기 30분 전에 맞춘다(N-B2).
     * 만날 시간을 그대로 두면 마감도 그대로 둔다. 예전 규칙(만날 시간까지 모집)으로 올린 공고의 문구만 고쳐도
     * 마감이 지난 시각으로 당겨져 바로 닫히지 않게 한다.
     * 상태·권한·값 검사는 서비스(PostEditService)가 한다.
     */
    public Post edit(String message, LocalDateTime meetingAt, String location, int targetCount) {
        LocalDateTime byMeeting = meetingAt.minus(RecruitWindow.CLOSE_BEFORE_MEETING);
        LocalDateTime until = meetingAt.equals(this.meetingAt) || !byMeeting.isBefore(this.expiredAt) ? this.expiredAt : byMeeting;
        return new Post(this.postId, this.memberId, targetCount, this.status, this.createdAt, until,
                meetingAt, location, message, this.closeReason, this.version + 1);
    }

    /** 작성자 취소. 마감 사유는 지운다(상태 CANCELED 가 이유다). */
    public Post cancel() {
        return new Post(this.postId, this.memberId, this.targetCount, Status.CANCELED, this.createdAt, this.expiredAt,
                this.meetingAt, this.location, this.message, null, this.version + 1);
    }
}
