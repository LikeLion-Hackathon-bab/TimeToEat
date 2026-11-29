package com.example.timetoeat.domain.invitation.adap.in.web;

import com.example.timetoeat.domain.invitation.adap.in.dto.InvitationListResponse;
import com.example.timetoeat.domain.invitation.application.port.in.usecase.GetInvitationUseCase;
import com.example.timetoeat.domain.invitation.application.port.in.usecase.InvitationUseCase;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.common.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/invitations")
@RequiredArgsConstructor
@Tag(name = "invitation-controller")
public class InvitationQueryController {

    private final GetInvitationUseCase getInvitationUseCase;

    @GetMapping
    public ApiResponse<List<InvitationListResponse>> getInvitationList(
        @AuthenticationPrincipal(expression = "memberId") Long memberId
    ) {
        if (memberId == null) {
            throw new IllegalStateException("로그인이 필요한 서비스입니다.");
        }
        List<InvitationListResponse> invitationList = getInvitationUseCase.getInvitationList(new MemberId(memberId));
        return ApiResponse.success(invitationList);
    }

    /** 내가 보낸 초대(#344). 최근 30일, 최대 50건. status 는 PENDING·APPROVED·REJECTED·CANCELLED·EXPIRED. */
    @GetMapping("/sent")
    public ApiResponse<List<com.example.timetoeat.domain.invitation.adap.in.dto.SentInvitationResponse>> getSentInvitations(
            @AuthenticationPrincipal(expression = "memberId") Long viewer) {
        if (viewer == null) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNAUTHORIZED);
        return ApiResponse.success(getInvitationUseCase.getSentInvitations(new MemberId(viewer)));
    }

    /** 초대 한 건(#344). 보낸 사람·받은 사람만, 아니면 404. */
    @GetMapping("/{invitationId:\\d+}")
    public ApiResponse<com.example.timetoeat.domain.invitation.adap.in.dto.InvitationDetailResponse> getInvitation(
            @AuthenticationPrincipal(expression = "memberId") Long viewer,
            @org.springframework.web.bind.annotation.PathVariable long invitationId) {
        if (viewer == null) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNAUTHORIZED);
        return ApiResponse.success(getInvitationUseCase.getInvitation(new MemberId(viewer),
                new com.example.timetoeat.domain.invitation.domain.vo.InvitationId(invitationId)));
    }

    @GetMapping("/accepted")
    public ApiResponse<List<Long>> getAcceptedRooms(
            @AuthenticationPrincipal(expression = "memberId") Long viewer) {
        if (viewer == null) throw new org.springframework.web.server.ResponseStatusException(
                org.springframework.http.HttpStatus.UNAUTHORIZED);
        return ApiResponse.success(getInvitationUseCase.getAcceptedRoomIds(new MemberId(viewer)));
    }
}
