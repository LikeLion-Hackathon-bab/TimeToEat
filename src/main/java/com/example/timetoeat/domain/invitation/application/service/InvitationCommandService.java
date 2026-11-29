package com.example.timetoeat.domain.invitation.application.service;

import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.invitation.application.port.in.command.SendInvitationCommand;
import com.example.timetoeat.domain.invitation.application.port.in.usecase.InvitationUseCase;
import com.example.timetoeat.domain.invitation.application.port.out.LoadInvitation;
import com.example.timetoeat.domain.invitation.application.port.out.PublishEventPort;
import com.example.timetoeat.domain.invitation.application.port.out.SaveInvitation;
import com.example.timetoeat.domain.invitation.domain.*;
import com.example.timetoeat.domain.invitation.domain.event.InvitationAcceptedEvent;
import com.example.timetoeat.domain.invitation.domain.event.InvitationRejectedEvent;
import com.example.timetoeat.domain.invitation.domain.event.InvitationSentEvent;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.invitation.exception.InvitationErrorCode;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional
public class InvitationCommandService implements InvitationUseCase {

    private final SaveInvitation saveInvitation;
    private final LoadInvitation loadInvitation;
    private final PublishEventPort publishEventPort;
    private final FriendDirectory friendDirectory;

    @Override
    public void sendInvitation(MemberId inviterId, SendInvitationCommand command) {
        // 가짜 시연 친구(음수 id) 등 회원 id가 될 수 없는 값은 400. 없는 양수 id는 아래 저장에서 404.
        Long inviteeId = command.inviteeId() == null ? null : command.inviteeId().getId();
        if (inviteeId == null || inviteeId <= 0) {
            throw new CustomException(GlobalErrorCode.BAD_REQUEST, "초대할 회원이 올바르지 않습니다.");
        }
        // F40: 더블클릭·동시 요청에도 같은 보낸이→받는이 PENDING 초대는 1건만. 쌍 잠금 뒤 확인해야 경합을 막는다.
        loadInvitation.lockPair(inviterId, command.inviteeId());
        if (loadInvitation.existsPending(inviterId, command.inviteeId())) {
            throw new CustomException(InvitationErrorCode.ALREADY_PENDING);
        }
        // 친구(FriendDirectory: 추천 코드 수령 관계, 시연 회원끼리)에게만. 자기 자신은 아래 Invitation 생성에서 거절.
        // 없는 회원 id도 친구가 아니므로 400(회원 존재 여부를 드러내지 않음).
        // 잠금 뒤에 확인한다: 잠금 전에 일반 조회를 하면 MySQL REPEATABLE READ 스냅숏이 잠금 전에 잡혀
        // existsPending 이 동시에 커밋된 초대를 못 보고 중복 PENDING 이 생긴다.
        if (!inviteeId.equals(inviterId.getId()) && !friendDirectory.friendIdsOf(inviterId.getId()).contains(inviteeId)) {
            throw new CustomException(InvitationErrorCode.NOT_FRIEND);
        }
        Invitation invitation = Invitation.withoutId(
                inviterId,
                command.inviteeId(),
                command.message()
        );
        Invitation saved = saveInvitation.save(invitation);
        publishEventPort.publishEvent(new InvitationSentEvent(saved));
    }

    @Override
    public String acceptInvitation(MemberId memberId, InvitationId invitationId) {
        Invitation invitation = pendingForRecipient(memberId, invitationId);
        // 초대를 받은 뒤 친구를 끊었으면 수락할 수 없다(거절은 된다). 초대는 친구에게만 보내므로 지금 친구인지 다시 본다.
        if (!friendDirectory.areFriends(memberId.getId(), invitation.inviterId().getId())) {
            throw new CustomException(InvitationErrorCode.NO_LONGER_FRIEND);
        }

        Invitation acceptedInvitation = invitation.accept();
        Invitation savedInvitation = saveInvitation.save(acceptedInvitation);
        InvitationMatchingResult invitationMatchingResult = InvitationMatchingResult.create(savedInvitation);
        publishEventPort.publishEvent(new InvitationAcceptedEvent(invitationMatchingResult));
        return String.valueOf(savedInvitation.invitationId().id());
    }

    @Override
    public void rejectInvitation(MemberId memberId, InvitationId invitationId) {
        Invitation invitation = pendingForRecipient(memberId, invitationId);

        Invitation rejectedInvitation = invitation.reject();
        Invitation savedInvitation = saveInvitation.save(rejectedInvitation);
        publishEventPort.publishEvent(new InvitationRejectedEvent(savedInvitation));
    }
    private Invitation pendingForRecipient(MemberId viewer, InvitationId id) {
        var invitation = loadInvitation.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!invitation.inviteeId().equals(viewer)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (invitation.status() != InvitationStatus.PENDING)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 처리된 초대입니다.");
        return invitation;
    }
}
