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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class InvitationCommandService implements InvitationUseCase {

    private final SaveInvitation saveInvitation;
    private final LoadInvitation loadInvitation;
    private final PublishEventPort publishEventPort;
    private final FriendDirectory friendDirectory;
    private final com.example.timetoeat.domain.plans.meeting.RoomLeaveService leaving;
    private final java.time.Clock clock;
    /** 그룹 초대(#399). 그룹에 묶인 초대는 수락·거절·취소 앞에서 그룹 행을 먼저 잠근다. */
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationService groups;
    /** 받은 사람이 답할 수 있는 시간(#344). 기본 24시간. */
    private final java.time.Duration responseTime;
    /** 같은 친구에게 24시간 안에 보낼 수 있는 초대 수. 취소·만료된 것도 센다(보안 재검토, 알림 반복 막기). */
    static final int DAILY_LIMIT_PER_FRIEND = 5;

    @org.springframework.beans.factory.annotation.Autowired
    public InvitationCommandService(SaveInvitation saveInvitation, LoadInvitation loadInvitation,
                                    PublishEventPort publishEventPort, FriendDirectory friendDirectory,
                                    com.example.timetoeat.domain.plans.meeting.RoomLeaveService leaving,
                                    java.time.Clock clock,
                                    @org.springframework.beans.factory.annotation.Value("${invitation.response-hours:24}") long responseHours,
                                    com.example.timetoeat.domain.invitation.group.GroupInvitationService groups) {
        this.saveInvitation = saveInvitation;
        this.loadInvitation = loadInvitation;
        this.publishEventPort = publishEventPort;
        this.friendDirectory = friendDirectory;
        this.leaving = leaving;
        this.clock = clock;
        this.responseTime = java.time.Duration.ofHours(responseHours);
        this.groups = groups;
    }

    /** 그룹 초대 없이 쓰는 생성자(단위 시험). */
    public InvitationCommandService(SaveInvitation saveInvitation, LoadInvitation loadInvitation,
                                    PublishEventPort publishEventPort, FriendDirectory friendDirectory,
                                    com.example.timetoeat.domain.plans.meeting.RoomLeaveService leaving,
                                    java.time.Clock clock, long responseHours) {
        this(saveInvitation, loadInvitation, publishEventPort, friendDirectory, leaving, clock, responseHours, null);
    }

    /** 그룹 소속이면 그룹 행을 잠근다. 그룹이 이미 확정·종료됐으면 늦은 답은 409. */
    private java.util.Optional<com.example.timetoeat.domain.invitation.group.GroupInvitationStore.Group> openGroupOf(InvitationId id) {
        if (groups == null) return java.util.Optional.empty();
        var group = groups.lockGroupOf(id.id());
        if (group.isPresent() && !group.get().open()) throw new CustomException(InvitationErrorCode.GROUP_CLOSED);
        return group;
    }

    @Override
    public void sendInvitation(MemberId inviterId, SendInvitationCommand command) {
        // 가짜 시연 친구(음수 id) 등 회원 id가 될 수 없는 값은 400. 없는 양수 id는 아래 저장에서 404.
        Long inviteeId = command.inviteeId() == null ? null : command.inviteeId().getId();
        if (inviteeId == null || inviteeId <= 0) {
            throw new CustomException(GlobalErrorCode.BAD_REQUEST, "초대할 회원이 올바르지 않습니다.");
        }
        // F40: 더블클릭·동시 요청에도 같은 보낸이→받는이 PENDING 초대는 1건만. 쌍 잠금 뒤 확인해야 경합을 막는다.
        loadInvitation.lockPair(inviterId, command.inviteeId());
        java.time.LocalDateTime now = java.time.LocalDateTime.now(clock);
        // 마감이 지났는데 아직 정리되지 않은 대기 초대는 먼저 만료로 바꾼다. 그래야 같은 친구에게 다시 보낼 수 있다(#344).
        loadInvitation.expireDuePair(inviterId, command.inviteeId(), now);
        if (loadInvitation.existsPending(inviterId, command.inviteeId())) {
            throw new CustomException(InvitationErrorCode.ALREADY_PENDING);
        }
        // 취소하고 다시 보내기를 되풀이하면 받는 사람에게 알림이 계속 간다. 같은 친구에게는 24시간에 5번까지.
        if (loadInvitation.countSentSince(inviterId, command.inviteeId(), now.minusHours(24)) >= DAILY_LIMIT_PER_FRIEND) {
            throw new CustomException(InvitationErrorCode.TOO_MANY);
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
                command.message(),
                now,
                responseTime
        );
        Invitation saved = saveInvitation.save(invitation);
        publishEventPort.publishEvent(new InvitationSentEvent(saved));
    }

    @Override
    public String acceptInvitation(MemberId memberId, InvitationId invitationId) {
        var group = openGroupOf(invitationId);
        Invitation invitation = pendingForRecipient(memberId, invitationId);
        // 초대를 받은 뒤 친구를 끊었으면 수락할 수 없다(거절은 된다). 초대는 친구에게만 보내므로 지금 친구인지 다시 본다.
        if (!friendDirectory.areFriends(memberId.getId(), invitation.inviterId().getId())) {
            throw new CustomException(InvitationErrorCode.NO_LONGER_FRIEND);
        }

        Invitation acceptedInvitation = invitation.accept();
        Invitation savedInvitation = saveInvitation.save(acceptedInvitation);
        InvitationMatchingResult invitationMatchingResult = InvitationMatchingResult.create(savedInvitation);
        publishEventPort.publishEvent(new InvitationAcceptedEvent(invitationMatchingResult));
        group.ifPresent(groups::afterAnswer); // 모두 답했으면 바로 확정
        return String.valueOf(savedInvitation.invitationId().id());
    }

    @Override
    public void rejectInvitation(MemberId memberId, InvitationId invitationId) {
        var group = openGroupOf(invitationId);
        Invitation invitation = pendingForRecipient(memberId, invitationId);

        Invitation rejectedInvitation = invitation.reject();
        Invitation savedInvitation = saveInvitation.save(rejectedInvitation);
        publishEventPort.publishEvent(new InvitationRejectedEvent(savedInvitation));
        group.ifPresent(groups::afterAnswer);
    }
    private Invitation pendingForRecipient(MemberId viewer, InvitationId id) {
        var invitation = loadInvitation.findById(id).orElseThrow(() ->
                new ResponseStatusException(HttpStatus.NOT_FOUND));
        if (!invitation.inviteeId().equals(viewer)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        if (invitation.status() == InvitationStatus.EXPIRED || invitation.isExpiredAt(java.time.LocalDateTime.now(clock)))
            throw new CustomException(InvitationErrorCode.EXPIRED);
        if (invitation.status() != InvitationStatus.PENDING)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 처리된 초대입니다.");
        return invitation;
    }

    /**
     * 초대 취소(#344). 주소 하나로 두 경우를 받는다.
     * 대기 중: 보낸 사람만 취소한다(받은 사람은 거절). 마감이 지났으면 409 INVITATION_EXPIRED.
     * 그 밖(수락됨·취소됨 등): 수락된 초대의 대기실 나가기(F46, RoomLeaveService)로 넘긴다. 이미 취소된 초대는 204.
     *
     * 잠금: 초대 행을 먼저 FOR UPDATE 로 읽는다. 수락·거절(조건부 UPDATE), 확정 결과 저장(같은 행 잠금),
     * 다른 취소와 이 행에서 직렬화된다. 일반 조회를 먼저 하면 스냅숏이 잠금 전에 잡혀
     * RoomLeaveService 의 확정 여부 확인이 옛 상태를 보고, 확정된 약속의 초대를 취소할 수 있었다.
     */
    @Override
    public void cancelInvitation(MemberId viewer, InvitationId invitationId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        // 그룹 행을 먼저 잠근다(잠금 순서: 그룹 → 초대). 확정·종료된 그룹도 나가기는 받으므로 상태로 거르지 않는다.
        var group = groups == null ? java.util.Optional.<com.example.timetoeat.domain.invitation.group.GroupInvitationStore.Group>empty()
                : groups.lockGroupOf(invitationId.id());
        var invitation = loadInvitation.findForUpdate(invitationId)
                .filter(i -> viewer.equals(i.inviterId()) || viewer.equals(i.inviteeId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."));
        java.time.LocalDateTime now = java.time.LocalDateTime.now(clock);
        if (invitation.status() == InvitationStatus.EXPIRED || invitation.isExpiredAt(now))
            throw new CustomException(InvitationErrorCode.EXPIRED);
        if (invitation.status() == InvitationStatus.PENDING) {
            if (!viewer.equals(invitation.inviterId())) throw new CustomException(InvitationErrorCode.NOT_INVITER);
            // 잠금을 잡은 뒤라 대기 중·마감 전이 그대로다. 조건부 UPDATE 는 마지막 방어.
            if (!saveInvitation.cancelPending(invitationId, viewer, now))
                throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 처리된 초대입니다.");
            group.ifPresent(groups::afterAnswer);
            return;
        }
        if (group.isPresent()) {
            // 그룹 초대의 수락 뒤 취소 = 그룹 대기실에서 나가기(1:1 방은 없다)
            if (invitation.status() == InvitationStatus.CANCELLED) return;
            groups.leaveByInvitation(viewer.getId(), group.get(), invitationId.id());
            return;
        }
        leaving.cancelInvitation(viewer.getId(), invitationId.id());
    }
}
