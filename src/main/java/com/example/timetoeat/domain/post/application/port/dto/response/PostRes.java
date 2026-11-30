package com.example.timetoeat.domain.post.application.port.dto.response;

import com.example.timetoeat.domain.post.application.port.dto.AuthorInfo;
import com.example.timetoeat.domain.post.application.port.dto.ParticipationInfo;

import java.time.LocalDateTime;
import java.util.List;

public record PostRes(
        Long postId,
        LocalDateTime createdAt,
        AuthorInfo author,
        String message,
        LocalDateTime meetingAt,
        String location,
        List<ParticipationInfo> participants,
        int targetCount,
        LocalDateTime expiredAt,
        /**
         * 추가 필드(검증 14 O1). 기존 필드는 그대로다.
         * status: OPEN | CLOSED | COMPLETED. 만료 시각이 지났는데 스케줄러(1분 주기)가 아직 마감하지 않은 공고도 CLOSED로 준다.
         * closeReason: OPEN이면 null, 아니면 MANUAL(작성자 마감, Client '마감') | FULL(인원 충족) | EXPIRED(기간 만료, Client '기간 만료').
         * close()가 expiredAt을 마감 시각으로 덮어쓰므로 Client는 expiredAt 대신 closeReason으로 구분한다.
         * 사유를 모르는 옛 공고(마이그레이션 전 CLOSED)는 null일 수 있다.
         */
        String status,
        String closeReason,
        /**
         * 요청한 회원이 이 공고에 이미 참여했는지. 작성자 본인은 참여자가 아니므로 false다.
         * Client는 새로고침 뒤에도 이 값으로 '참여 완료'를 보여 준다.
         */
        boolean joinedByMe,
        /**
         * 공고 내용 버전. 수정(PATCH)·취소할 때마다 1씩 오른다. 수정 요청에 이 값을 그대로 보내고,
         * 그 사이 다른 곳에서 고쳤으면 409를 받는다. status 에는 CANCELED(작성자가 내림)도 올 수 있다.
         */
        long version,
        /** 승인제 공고면 true. 참여 요청이 '신청'이 되고 작성자가 승인해야 인원에 들어간다(E2E-12). */
        boolean approvalRequired,
        /** 승인제 공고에서 요청한 회원의 신청 상태. 없으면 null, 대기 중 PENDING, 거절됨 REJECTED. 승인되면 participants 에 들어가고 null. */
        String myRequest,
        /** 작성자 본인에게만 대기 중 신청 수. 다른 사람에게는 0. */
        int pendingCount,
        /** 요청한 회원이 빈자리 알림을 켜 두었는지. */
        boolean subscribedByMe,
        /** 켜 두었지만 공고가 끝나 더는 알림이 오지 않음(확정·취소·만날 시간 지남). subscribedByMe 가 false면 false. */
        boolean subscriptionEnded
){
}
