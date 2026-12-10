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
    NO_LONGER_FRIEND(HttpStatus.FORBIDDEN, "INVITATION_NO_LONGER_FRIEND", "친구가 아니어서 이 초대를 수락할 수 없습니다."),
    // 취소하고 다시 보내기를 반복해 받는 사람에게 알림이 계속 가는 것을 막는다(#344 보안 재검토)
    TOO_MANY(HttpStatus.TOO_MANY_REQUESTS, "INVITATION_TOO_MANY", "같은 친구에게는 하루에 5번까지 초대할 수 있어요."),
    // 그룹 초대(#399)
    GROUP_SIZE(HttpStatus.BAD_REQUEST, "INVITATION_GROUP_SIZE", "그룹 초대는 친구 2~5명에게 보낼 수 있어요."),
    GROUP_CLOSED(HttpStatus.CONFLICT, "INVITATION_GROUP_CLOSED", "이미 확정됐거나 끝난 그룹 초대예요."),
    GROUP_NO_ACCEPT(HttpStatus.CONFLICT, "INVITATION_GROUP_NO_ACCEPT", "아직 수락한 친구가 없어요."),
    // 이미 수락한 사람과 차단 관계(어느 쪽이든)면 같은 대기실에 넣지 않는다. 누가·어느 쪽이 차단했는지 드러내지 않게 문구를 하나로 둔다
    GROUP_UNAVAILABLE(HttpStatus.CONFLICT, "INVITATION_GROUP_UNAVAILABLE", "이 그룹 초대는 수락할 수 없어요.");

    private final HttpStatus httpStatus;
    private final String code;
    private final String message;

    InvitationErrorCode(HttpStatus httpStatus, String code, String message) {
        this.httpStatus = httpStatus; this.code = code; this.message = message;
    }
}
