package com.example.timetoeat.domain.invitation.application.service;

import com.example.timetoeat.domain.invitation.adap.in.data.InvitationDetailData;
import com.example.timetoeat.domain.invitation.adap.in.data.InvitationListData;
import com.example.timetoeat.domain.invitation.adap.in.data.SentInvitationData;
import com.example.timetoeat.domain.invitation.adap.in.dto.InvitationDetailResponse;
import com.example.timetoeat.domain.invitation.adap.in.dto.InvitationListResponse;
import com.example.timetoeat.domain.invitation.adap.in.dto.SentInvitationResponse;
import com.example.timetoeat.domain.invitation.application.port.in.usecase.GetInvitationUseCase;
import com.example.timetoeat.domain.invitation.application.port.out.LoadInvitationList;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.plans.meeting.ConfirmedInvitationRepository;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class InvitationQueryService implements GetInvitationUseCase {

    /** 보낸 초대 목록은 최근 30일, 최대 50건(#344). 오래된 초대는 다시 볼 일이 거의 없다. */
    static final Duration SENT_WINDOW = Duration.ofDays(30);
    static final int SENT_LIMIT = 50;

    private final LoadInvitationList loadInvitationList;
    private final ConfirmedInvitationRepository results;
    private final Clock clock;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationStore groups;

    @Override
    public List<InvitationListResponse> getInvitationList(MemberId inviteeId) {
        List<InvitationListData> invitationList = loadInvitationList.findInvitationListById(inviteeId, LocalDateTime.now(clock));
        var groupOf = groups.groupsOf(invitationList.stream().map(i -> i.invitationId().id()).toList());

        return invitationList.stream()
                .map(invitation -> new InvitationListResponse(
                    invitation.invitationId().id(),
                    invitation.inviterName(),
                    invitation.inviterProfileImageUrl(),
                    invitation.message(),
                    invitation.createdAt(),
                    invitation.expiresAt(),
                    groupOf.get(invitation.invitationId().id())
                ))
                .collect(Collectors.toList());
    }

    @Override
    public List<SentInvitationResponse> getSentInvitations(MemberId inviterId) {
        LocalDateTime now = LocalDateTime.now(clock);
        List<SentInvitationData> sent = loadInvitationList.findSent(inviterId, now.minus(SENT_WINDOW), SENT_LIMIT);
        List<Long> approved = sent.stream().filter(s -> s.status() == InvitationStatus.APPROVED)
                .map(s -> s.invitationId().id()).toList();
        Set<Long> withMeeting = approved.isEmpty() ? Set.of()
                : results.findAllById(approved).stream().map(m -> m.getInvitationId()).collect(Collectors.toCollection(HashSet::new));
        var groupOf = groups.groupsOf(sent.stream().map(s -> s.invitationId().id()).toList());
        // 그룹 초대의 약속 여부는 그룹 결과로 본다. 그룹마다 묻지 않고 한 번에 읽는다(Q-2)
        Set<Long> groupMeeting = groups.withResult(new HashSet<>(groupOf.values()));
        return sent.stream().map(s -> new SentInvitationResponse(
                s.invitationId().id(),
                s.inviteeId(),
                s.inviteeName(),
                s.inviteeProfileImageUrl(),
                s.message(),
                effective(s.status(), s.expiresAt(), now).name(),
                s.createdAt(),
                s.expiresAt(),
                withMeeting.contains(s.invitationId().id()) || (groupOf.containsKey(s.invitationId().id())
                        && s.status() == InvitationStatus.APPROVED // 빠진 친구는 약속 없음(#441)
                        && groupMeeting.contains(groupOf.get(s.invitationId().id()))),
                groupOf.get(s.invitationId().id())
        )).toList();
    }

    /** 초대 한 건(#344). 보낸 사람·받은 사람이 아니면 있는지도 드러내지 않고 404. */
    @Override
    public InvitationDetailResponse getInvitation(MemberId viewer, InvitationId invitationId) {
        InvitationDetailData d = loadInvitationList.findDetail(invitationId)
                .filter(i -> viewer.getId().equals(i.inviterId()) || viewer.getId().equals(i.inviteeId()))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다."));
        LocalDateTime now = LocalDateTime.now(clock);
        InvitationStatus status = effective(d.status(), d.expiresAt(), now);
        Long groupId = groups.groupOf(invitationId.id()).orElse(null);
        boolean hasMeeting = status == InvitationStatus.APPROVED
                && (groupId == null ? results.existsById(invitationId.id()) : groups.hasResult(groupId));
        return new InvitationDetailResponse(
                d.invitationId().id(),
                viewer.getId().equals(d.inviterId()) ? "SENT" : "RECEIVED",
                d.inviterId(), d.inviterName(), d.inviterProfileImageUrl(),
                d.inviteeId(), d.inviteeName(), d.inviteeProfileImageUrl(),
                d.message(), status.name(), d.createdAt(), d.expiresAt(), hasMeeting, groupId);
    }

    /** 마감이 지난 대기 초대는 스케줄러가 바꾸기 전에도 EXPIRED 로 보인다. */
    private static InvitationStatus effective(InvitationStatus status, LocalDateTime expiresAt, LocalDateTime now) {
        return status == InvitationStatus.PENDING && expiresAt != null && !now.isBefore(expiresAt)
                ? InvitationStatus.EXPIRED : status;
    }

    @Override
    public List<Long> getAcceptedRoomIds(MemberId viewer) {
        return loadInvitationList.getAcceptedRoomIds(viewer);
    }
}
