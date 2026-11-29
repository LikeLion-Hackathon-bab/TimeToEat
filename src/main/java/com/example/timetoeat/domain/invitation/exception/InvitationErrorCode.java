package com.example.timetoeat.domain.invitation.exception;

import com.example.timetoeat.global.error.BaseError;
import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public enum InvitationErrorCode implements BaseError {

    ALREADY_PENDING(HttpStatus.CONFLICT, "INVITATION_ALREADY_PENDING", "이미 보낸 초대장이 있어요."),
    NOT_FRIEND(HttpStatus.BAD_REQUEST, "INVITATION_NOT_FRIEND", "친구에게만 초대를 보낼 수 있어요."),
    // 응답 마감(#344)이 지난 초대에 수락·거절·취소
    EXPIRED(HttpStatus.CONFLICT, "INVITATION_EXPIRED", "응답 기한이 지난 초대예요."),
    // 대기 중 초대는 보낸 사람만 취소한다. 받은 사람은 거절을 쓴다(#344)
    NOT_INVITER(HttpStatus.FORBIDDEN, "INVITATION_NOT_INVITER", "보낸 사람만 초대를 취소할 수 있어요."),
    // 초대를 받은 뒤 친구 관계가 끊긴 경우
    NO_LONGER_FRIEND(HttpStatus.FORBIDDEN, "INVITATION_NO_LONGER_FRIEND", "친구가 아니어서 이 초대를 수락할 수 없습니다.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    InvitationErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus; this.code = code; this.message = message;
    }
}
