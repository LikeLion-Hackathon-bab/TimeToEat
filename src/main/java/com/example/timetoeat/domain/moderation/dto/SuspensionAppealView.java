package com.example.timetoeat.domain.moderation.dto;

import com.example.timetoeat.domain.moderation.entity.AppealStatus;
import com.example.timetoeat.domain.moderation.entity.SuspensionAppeal;

import java.time.LocalDateTime;

/**
 * 정지 안내 화면이 보는 값. suspended=false 면 정지가 풀린 것(다시 로그인).
 * contactEmail 은 버튼으로 보내기 어려울 때 쓰는 운영 문의 주소(개인정보 처리방침의 연락처와 같은 값).
 * 정지 사유(관리자 메모)는 보여 주지 않는다. 신고한 사람이 드러날 수 있어서다.
 */
public record SuspensionAppealView(boolean suspended, LocalDateTime suspendedAt, boolean canAppeal, Appeal appeal,
                                   String contactEmail) {
    public record Appeal(AppealStatus status, String reason, LocalDateTime createdAt, String decisionNote, LocalDateTime decidedAt) {
        public static Appeal from(SuspensionAppeal a) {
            return new Appeal(a.getStatus(), a.getReason(), a.getCreatedAt(), a.getDecisionNote(), a.getDecidedAt());
        }
    }
}
