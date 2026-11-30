package com.example.timetoeat.domain.invitation.group;

import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

/**
 * 그룹 초대(#399).
 * POST /send: 친구 2~5명에게 한 번에. Idempotency-Key 헤더가 같으면 같은 그룹을 돌려준다.
 * 받은 사람의 수락·거절은 1:1 과 같은 주소(/api/v1/invitations/{invitationId}/accept|reject)를 쓴다.
 */
@RestController
@RequestMapping("/api/v1/invitations/groups")
@RequiredArgsConstructor
@Tag(name = "invitation-group-controller")
public class GroupInvitationController {
    private final GroupInvitationService service;
    private final GroupInvitationQuery query;

    public record SendGroupRequest(@NotNull @Size(min = GroupInvitationService.MIN_INVITEES, max = GroupInvitationService.MAX_INVITEES)
                                   List<Long> inviteeIds,
                                   // 1:1 초대(InvitationRequest)와 같은 규칙
                                   @jakarta.validation.constraints.NotBlank(message = "초대 메시지를 입력해야 합니다.")
                                   @Size(max = 100, message = "초대 메시지는 100자 이내여야 합니다.") String message) {}

    public record SentGroup(long groupId) {}

    @PostMapping("/send")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<SentGroup> send(@AuthenticationPrincipal(expression = "memberId") Long viewer,
                                       @RequestHeader(value = "Idempotency-Key", required = false) String key,
                                       @RequestBody @Valid SendGroupRequest request) {
        long id = service.send(viewer == null ? null : new MemberId(viewer), request.inviteeIds(), request.message(), key);
        return ApiResponse.success(new SentGroup(id));
    }

    @GetMapping("/{groupId:\\d+}")
    public ApiResponse<GroupInvitationQuery.Detail> detail(@AuthenticationPrincipal(expression = "memberId") Long viewer,
                                                           @PathVariable long groupId) {
        return ApiResponse.success(query.detail(viewer(viewer), groupId));
    }

    /** 들어갈 수 있는 그룹 대기실(확정됐고 결과 전). */
    @GetMapping("/rooms")
    public ApiResponse<List<Long>> rooms(@AuthenticationPrincipal(expression = "memberId") Long viewer) {
        return ApiResponse.success(query.rooms(viewer(viewer)));
    }

    /** 지금 확정. 보낸 사람만. 수락한 친구가 없으면 409 INVITATION_GROUP_NO_ACCEPT. */
    @PostMapping("/{groupId}/confirm")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void confirm(@AuthenticationPrincipal(expression = "memberId") Long viewer, @PathVariable long groupId) {
        service.confirm(viewer(viewer), groupId);
    }

    /** 그룹 전체 취소. 보낸 사람만. 확정 뒤면 대기실 해산. */
    @PostMapping("/{groupId}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@AuthenticationPrincipal(expression = "memberId") Long viewer, @PathVariable long groupId) {
        service.cancel(viewer(viewer), groupId);
    }

    @PostMapping("/{groupId}/enter")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void enter(@AuthenticationPrincipal(expression = "memberId") Long viewer, @PathVariable long groupId) {
        service.enter(viewer, groupId);
    }

    /** 대기실 나가기. 보낸 사람이 나가거나 수락한 사람이 모두 나가면 해산. */
    @PostMapping("/{groupId}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@AuthenticationPrincipal(expression = "memberId") Long viewer, @PathVariable long groupId) {
        service.leave(viewer(viewer), groupId);
    }

    private static long viewer(Long viewer) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        return viewer;
    }
}
