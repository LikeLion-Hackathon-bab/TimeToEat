package com.example.timetoeat.domain.plans.meeting;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.List;
import com.example.timetoeat.global.security.InternalKeys;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import com.example.timetoeat.global.auth.LoginMemberId;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.example.timetoeat.global.common.ApiResponse;

@RestController
@RequestMapping("/api/v1/meetings")
class MeetingController {
    private final MeetingService service;
    /** Socket → Spring 방향 키(SOCKET_TO_SPRING_KEY)와 옮기는 동안 함께 받는 예전 키(ROOM_RESULT_KEY). */
    private final String key;
    private final String legacyKey;
    private final RoomEntryService roomEntry;
    private final MeetingCancelService cancels;
    private final MeetingAttendanceService attendance;
    private final WaitingNudgeService nudges;
    MeetingController(MeetingService service, RoomEntryService roomEntry, MeetingCancelService cancels,
                      MeetingAttendanceService attendance, WaitingNudgeService nudges, @Value("${SOCKET_TO_SPRING_KEY:}") String key,
                      @Value("${ROOM_RESULT_KEY:}") String legacyKey) {
        this.service = service;
        this.roomEntry = roomEntry;
        this.cancels = cancels;
        this.attendance = attendance;
        this.nudges = nudges;
        this.key = key;
        this.legacyKey = legacyKey;
    }
    /**
     * restaurant: 대체 글자(사람이 적은 식당 이름, 없으면 '{메뉴} 식당').
     * restaurantRef: 카카오 장소 참조(선택, #484). 이상한 값은 버리고 결과는 저장한다(PlaceRef 참고).
     * restaurantPlace: 옛 Socket 값. 카카오 ID·장소 페이지만 쓰고 좌표·주소는 버린다.
     */
    record Selection(@NotBlank @Size(max=255) String restaurant, PlaceRef restaurantRef, RestaurantPlace restaurantPlace) {
        MeetingService.Places places() { return new MeetingService.Places(null, restaurantRef, restaurantPlace); }
    }
    /** 409 바디: 기존 형식 {code, message}에 data(저장된 결과)를 더한다. 기존 클라이언트는 data를 무시해도 된다. */
    @ExceptionHandler(MeetingService.AlreadyConfirmed.class)
    org.springframework.http.ResponseEntity<ApiResponse<Object>> alreadyConfirmed(MeetingService.AlreadyConfirmed e) {
        return org.springframework.http.ResponseEntity.status(HttpStatus.CONFLICT)
                .body(ApiResponse.builder().code("HTTP_409").message(e.message).data(e.stored).build());
    }
    private void requireRoomKey(String provided) {
        if (!InternalKeys.matches(provided, key, legacyKey))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    @PostMapping("/{id}/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void record(@PathVariable long id, @RequestHeader("X-Room-Key") String provided, @Valid @RequestBody Selection result) {
        requireRoomKey(provided);
        service.record(id, result.restaurant(), result.places());
    }
    /** meetingAt은 오프셋 포함 ISO 8601만 받는다. location·restaurant 는 대체 글자, 참조는 선택(#484). */
    record InvitationResult(Long invitationId, @NotNull java.time.OffsetDateTime meetingAt,
                            @NotBlank @Size(max=255) String location, @NotBlank @Size(max=255) String restaurant,
                            PlaceRef locationRef, PlaceRef restaurantRef, RestaurantPlace restaurantPlace) {
        MeetingService.Places places() { return new MeetingService.Places(locationRef, restaurantRef, restaurantPlace); }
    }
    @PostMapping("/invitations/{id}/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void recordInvitation(@PathVariable long id, @RequestHeader("X-Room-Key") String provided,
                          @Valid @RequestBody InvitationResult result) {
        requireRoomKey(provided);
        if (result.invitationId() != null && result.invitationId() != id)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "경로와 본문의 초대 번호가 다릅니다.");
        service.recordInvitation(id, result.meetingAt(), result.location(), result.restaurant(), result.places());
    }
    record InvitationGroupResult(Long groupId, @NotNull java.time.OffsetDateTime meetingAt,
                                 @NotBlank @Size(max=255) String location, @NotBlank @Size(max=255) String restaurant,
                                 PlaceRef locationRef, PlaceRef restaurantRef, RestaurantPlace restaurantPlace) {
        MeetingService.Places places() { return new MeetingService.Places(locationRef, restaurantRef, restaurantPlace); }
    }
    /** 그룹 초대 대기실 결과(#399). Socket 이 방 이름 invitation:g{id} 일 때 부른다. */
    @PostMapping("/invitation-groups/{id}/result")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void recordInvitationGroup(@PathVariable long id, @RequestHeader("X-Room-Key") String provided,
                               @Valid @RequestBody InvitationGroupResult result) {
        requireRoomKey(provided);
        if (result.groupId() != null && result.groupId() != id)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "경로와 본문의 그룹 번호가 다릅니다.");
        service.recordInvitationGroup(id, result.meetingAt(), result.location(), result.restaurant(), result.places());
    }
    @GetMapping("/invitation-groups/{id}")
    ApiResponse<MeetingService.View> invitationGroupDetail(@LoginMemberId Long viewer, @PathVariable long id) {
        return ApiResponse.success(service.invitationGroupDetail(viewer, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)), "밥약 상세");
    }
    @GetMapping("/invitations/{id}")
    ApiResponse<MeetingService.View> invitationDetail(@LoginMemberId Long viewer, @PathVariable long id) {
        return ApiResponse.success(service.invitationDetail(viewer, id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)), "밥약 상세");
    }
    @GetMapping
    ApiResponse<List<MeetingService.View>> list(@LoginMemberId Long viewer) {
        return ApiResponse.success(service.all(viewer), "밥약 목록");
    }
    @PostMapping("/rooms/{id}/enter")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void enter(@LoginMemberId Long viewer, @PathVariable long id) {
        roomEntry.enter(id, viewer);
    }
    /** 재촉할 사람. 화면이 대기실에서 아직 준비하지 않은 친구 id 를 보낸다. */
    record NudgeRequest(@NotNull @Size(min = 1, max = WaitingNudgeService.MAX_TARGETS) List<@NotNull Long> targets) {}
    /**
     * 대기실 재촉 알림. kind: announcement | invitation | group. 대기실 명단에 있는 사람만, 확정·취소 전에만.
     * 같은 사람에게는 5분에 한 번(누가 보내든). 응답 sent 는 보낸 수, waiting 은 방금 받아 건너뛴 수.
     */
    @PostMapping("/waiting/{kind}/{id}/nudge")
    ApiResponse<WaitingNudgeService.Result> nudge(@LoginMemberId Long viewer, @PathVariable String kind, @PathVariable long id,
                                                  @Valid @RequestBody NudgeRequest body) {
        return ApiResponse.success(nudges.nudge(viewer, kind, id, body.targets()), "재촉 알림");
    }
    @GetMapping("/rooms")
    ApiResponse<List<MeetingService.Room>> rooms(@LoginMemberId Long viewer) {
        return ApiResponse.success(service.rooms(viewer), "참여 중인 대기실");
    }
    /** 취소·철회 결과. outcome: CANCELLED | LEFT | LEFT_AND_CANCELLED(빠진 뒤 혼자 남아 자동 취소). */
    record CancelResult(String outcome) {}

    /** 취소 본문(선택). note: SCHEDULE | HEALTH | PLACE_TIME | PEOPLE, 함께하는 사람의 취소 알림에 붙는다(D-12). 본문 없이 보내도 된다. */
    record CancelRequest(String note) {}
    private static CancelNote noteOf(CancelRequest body) { return body == null ? null : CancelNote.parse(body.note()); }

    /** 공고 밥약 취소(#331). 공고를 올린 사람만. 이미 취소됐으면 같은 결과(재전송 안전). */
    @PostMapping("/{id}/cancel")
    ApiResponse<CancelResult> cancel(@LoginMemberId Long viewer, @PathVariable long id,
                                     @RequestBody(required = false) CancelRequest body) {
        return ApiResponse.success(new CancelResult(cancels.cancelAnnouncement(viewer, id, noteOf(body)).name()), "약속을 취소했어요.");
    }
    /** 공고 밥약에서 빠지기(#331). 참여자만. */
    @PostMapping("/{id}/leave")
    ApiResponse<CancelResult> leave(@LoginMemberId Long viewer, @PathVariable long id) {
        return ApiResponse.success(new CancelResult(cancels.leaveAnnouncement(viewer, id).name()), "약속에서 빠졌어요.");
    }
    /** 초대 밥약 취소(#331). 두 사람 중 누구든. */
    @PostMapping("/invitations/{id}/cancel")
    ApiResponse<CancelResult> cancelInvitation(@LoginMemberId Long viewer, @PathVariable long id,
                                               @RequestBody(required = false) CancelRequest body) {
        return ApiResponse.success(new CancelResult(cancels.cancelInvitation(viewer, id, noteOf(body)).name()), "약속을 취소했어요.");
    }
    /** 그룹 초대 밥약 취소(#441). 초대를 보낸 사람만. */
    @PostMapping("/invitation-groups/{id}/cancel")
    ApiResponse<CancelResult> cancelInvitationGroup(@LoginMemberId Long viewer, @PathVariable long id,
                                                    @RequestBody(required = false) CancelRequest body) {
        return ApiResponse.success(new CancelResult(cancels.cancelInvitationGroup(viewer, id, noteOf(body)).name()), "약속을 취소했어요.");
    }
    /** 그룹 초대 밥약에서 빠지기(#441). 수락해서 들어온 친구만. */
    @PostMapping("/invitation-groups/{id}/leave")
    ApiResponse<CancelResult> leaveInvitationGroup(@LoginMemberId Long viewer, @PathVariable long id) {
        return ApiResponse.success(new CancelResult(cancels.leaveInvitationGroup(viewer, id).name()), "약속에서 빠졌어요.");
    }
    /** 참석 확인 본문. 본인 기록만 남기므로 대상 회원 칸이 없다(#345). */
    record AttendanceRequest(@NotNull Boolean attended) {}
    private static String attendanceMessage(MeetingAttendanceService.Result r) {
        return "ATTENDED".equals(r.myAttendance()) ? "참석을 확인했어요." : "못 갔다고 남겼어요.";
    }
    /** 공고 밥약 참석 확인(#345). 약속 시각부터 24시간, 참가자 본인만. */
    @PostMapping("/{id}/attendance")
    ApiResponse<MeetingAttendanceService.Result> attend(@LoginMemberId Long viewer, @PathVariable long id,
                                                        @Valid @RequestBody AttendanceRequest body) {
        var r = attendance.confirmAnnouncement(viewer, id, body.attended());
        return ApiResponse.success(r, attendanceMessage(r));
    }
    /** 초대 밥약 참석 확인(#345). */
    @PostMapping("/invitations/{id}/attendance")
    ApiResponse<MeetingAttendanceService.Result> attendInvitation(@LoginMemberId Long viewer, @PathVariable long id,
                                                                  @Valid @RequestBody AttendanceRequest body) {
        var r = attendance.confirmInvitation(viewer, id, body.attended());
        return ApiResponse.success(r, attendanceMessage(r));
    }
    /** 그룹 초대 밥약 참석 확인(#441). */
    @PostMapping("/invitation-groups/{id}/attendance")
    ApiResponse<MeetingAttendanceService.Result> attendInvitationGroup(@LoginMemberId Long viewer, @PathVariable long id,
                                                                       @Valid @RequestBody AttendanceRequest body) {
        var r = attendance.confirmInvitationGroup(viewer, id, body.attended());
        return ApiResponse.success(r, attendanceMessage(r));
    }
    @GetMapping("/{id}")
    ApiResponse<MeetingService.View> detail(@LoginMemberId Long viewer, @PathVariable long id) {
        return ApiResponse.success(service.list(viewer,id).stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)), "밥약 상세");
    }
}
