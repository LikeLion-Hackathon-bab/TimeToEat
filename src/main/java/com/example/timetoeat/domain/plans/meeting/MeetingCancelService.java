package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingCancelled;
import com.example.timetoeat.domain.notification.event.NotificationEvents.MeetingLeft;
import com.example.timetoeat.domain.notification.event.NotificationEvents.RoomKind;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 확정된 밥약 취소와 참가 철회(#331, E2E-18 5단계).
 *
 * 공고 밥약: 공고를 올린 사람만 취소한다. 참여자는 빠질(leave) 수 있고, 올린 사람 혼자 남으면 자동 취소다.
 *           올린 사람은 빠질 수 없다(공고의 주인이 바뀌면 글쓴이가 바뀌는 셈이라 위임 대신 취소로 한다).
 * 초대 밥약: 두 사람뿐이라 누구든 취소하면 끝난다(빠지기 = 취소).
 * 그룹 초대 밥약(#441): 공고와 같다. 초대를 보낸 사람만 취소하고, 수락해서 들어온 친구는 빠진다(내 초대가 CANCELLED가 되어
 *           명단에서 빠진다). 보낸 사람 혼자 남으면 자동 취소. 잠금은 그룹 행(결과 저장·참석 확인과 같은 행).
 * 지난 약속(만남 시각이 지금 이전)은 취소·철회하지 않는다. 이미 취소된 약속을 다시 취소하면 204(재전송 안전).
 *
 * 잠금: 공고/초대 행을 FOR UPDATE로 잡는다. 결과 저장(MeetingService.record), 대기실 나가기(RoomLeaveService)와
 * 같은 행에서 직렬화되어, 동시에 두 사람이 빠져도 '혼자 남음' 판정이 한 번만 난다.
 * 리마인더는 발송 때마다 상태와 참가자를 다시 읽으므로 따로 지울 예약이 없다(NotificationTriggerRecorder.remindUpcoming).
 */
@Service
@RequiredArgsConstructor
public class MeetingCancelService {
    private final PostRepository posts;
    private final ParticipationRepository participations;
    private final MeetingRepository meetings;
    private final InvitationRepository invitations;
    private final ConfirmedInvitationRepository invitationResults;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final com.example.timetoeat.domain.invitation.group.GroupInvitationStore groups;

    public enum Outcome { CANCELLED, LEFT, LEFT_AND_CANCELLED }

    private static String textOf(CancelNote note) { return note == null ? null : note.text(); }

    /** 공고 밥약 취소. 공고를 올린 사람만. */
    @Transactional
    public Outcome cancelAnnouncement(Long viewer, long postId) { return cancelAnnouncement(viewer, postId, null); }

    /** note: 취소 알림에 붙일 이유(D-12, 없으면 null) */
    @Transactional
    public Outcome cancelAnnouncement(Long viewer, long postId, CancelNote note) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var post = posts.findForUpdate(postId).orElseThrow(MeetingCancelService::notFound);
        var ownerId = post.getMember().getId();
        var members = announcementMembers(postId, ownerId);
        if (!members.contains(viewer)) throw notFound();
        var meeting = meetings.findById(postId).orElseThrow(MeetingCancelService::notFound);
        if (!ownerId.equals(viewer))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "공고를 올린 사람만 약속을 취소할 수 있어요.");
        if (meeting.isCancelled()) return Outcome.CANCELLED;
        requireUpcoming(post.getMeetingAt());
        meeting.cancel(viewer, MeetingStatus.CancelReason.BY_MEMBER, LocalDateTime.now(clock));
        events.publishEvent(new MeetingCancelled(RoomKind.ANNOUNCEMENT, postId, viewer, false, List.copyOf(members), textOf(note)));
        return Outcome.CANCELLED;
    }

    /** 공고 밥약에서 빠지기. 참여자만. 올린 사람 혼자 남으면 약속도 취소한다. */
    @Transactional
    public Outcome leaveAnnouncement(Long viewer, long postId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var post = posts.findForUpdate(postId).orElseThrow(MeetingCancelService::notFound);
        var ownerId = post.getMember().getId();
        var meeting = meetings.findById(postId).orElseThrow(MeetingCancelService::notFound);
        if (!announcementMembers(postId, ownerId).contains(viewer)) throw notFound();
        if (ownerId.equals(viewer))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "공고를 올린 사람은 빠질 수 없어요. 약속을 취소해 주세요.");
        if (meeting.isCancelled()) throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 취소된 약속이에요.");
        requireUpcoming(post.getMeetingAt());
        // 참여 행을 지운다: 빠진 사람에게는 이 약속이 목록·상세에서 사라지고(404), 리마인더도 가지 않는다.
        participations.deleteByPostAndMember(postId, viewer);
        var remaining = announcementMembers(postId, ownerId);
        if (remaining.size() < 2) {
            meeting.cancel(viewer, MeetingStatus.CancelReason.TOO_FEW_MEMBERS, LocalDateTime.now(clock));
            events.publishEvent(new MeetingCancelled(RoomKind.ANNOUNCEMENT, postId, viewer, true, List.copyOf(remaining)));
            return Outcome.LEFT_AND_CANCELLED;
        }
        events.publishEvent(new MeetingLeft(RoomKind.ANNOUNCEMENT, postId, viewer, remaining.size(), List.copyOf(remaining)));
        return Outcome.LEFT;
    }

    /** 초대 밥약 취소. 보낸 사람·받은 사람 누구든. */
    @Transactional
    public Outcome cancelInvitation(Long viewer, long invitationId) { return cancelInvitation(viewer, invitationId, null); }

    @Transactional
    public Outcome cancelInvitation(Long viewer, long invitationId, CancelNote note) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var inv = invitations.findForUpdate(invitationId)
                .filter(i -> i.getInviter().getId().equals(viewer) || i.getInvitee().getId().equals(viewer))
                .orElseThrow(MeetingCancelService::notFound);
        var meeting = invitationResults.findById(invitationId).orElseThrow(MeetingCancelService::notFound);
        if (meeting.isCancelled()) return Outcome.CANCELLED;
        requireUpcoming(meeting.getMeetingAt());
        meeting.cancel(viewer, MeetingStatus.CancelReason.BY_MEMBER, LocalDateTime.now(clock));
        events.publishEvent(new MeetingCancelled(RoomKind.INVITATION, invitationId, viewer, false,
                List.of(inv.getInviter().getId(), inv.getInvitee().getId()), textOf(note)));
        return Outcome.CANCELLED;
    }

    /** 그룹 초대 밥약 취소(#441). 초대를 보낸 사람만. */
    @Transactional
    public Outcome cancelInvitationGroup(Long viewer, long groupId) { return cancelInvitationGroup(viewer, groupId, null); }

    @Transactional
    public Outcome cancelInvitationGroup(Long viewer, long groupId, CancelNote note) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var group = groups.lock(groupId).orElseThrow(MeetingCancelService::notFound);
        var roster = groups.roster(group);
        if (!roster.contains(viewer)) throw notFound();
        var meeting = groups.result(groupId).orElseThrow(MeetingCancelService::notFound);
        if (group.inviterId() != viewer)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "초대를 보낸 사람만 약속을 취소할 수 있어요.");
        if (meeting.cancelled()) return Outcome.CANCELLED;
        requireUpcoming(meeting.meetingAt());
        groups.cancelMeeting(groupId, viewer, MeetingStatus.CancelReason.BY_MEMBER.name(), LocalDateTime.now(clock));
        events.publishEvent(new MeetingCancelled(RoomKind.INVITATION_GROUP, groupId, viewer, false, List.copyOf(roster), textOf(note)));
        return Outcome.CANCELLED;
    }

    /** 그룹 초대 밥약에서 빠지기(#441). 수락해서 들어온 친구만. 보낸 사람 혼자 남으면 약속도 취소한다. */
    @Transactional
    public Outcome leaveInvitationGroup(Long viewer, long groupId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var group = groups.lock(groupId).orElseThrow(MeetingCancelService::notFound);
        if (!groups.roster(group).contains(viewer)) throw notFound();
        var meeting = groups.result(groupId).orElseThrow(MeetingCancelService::notFound);
        if (group.inviterId() == viewer)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "초대를 보낸 사람은 빠질 수 없어요. 약속을 취소해 주세요.");
        if (meeting.cancelled()) throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 취소된 약속이에요.");
        requireUpcoming(meeting.meetingAt());
        var mine = groups.invitationOf(groupId, viewer).orElseThrow(MeetingCancelService::notFound);
        groups.moveInvitation(mine, "APPROVED", "CANCELLED"); // 명단·목록·리마인더에서 빠진다
        var remaining = groups.roster(group);
        if (remaining.size() < 2) {
            groups.cancelMeeting(groupId, viewer, MeetingStatus.CancelReason.TOO_FEW_MEMBERS.name(), LocalDateTime.now(clock));
            events.publishEvent(new MeetingCancelled(RoomKind.INVITATION_GROUP, groupId, viewer, true, List.copyOf(remaining)));
            return Outcome.LEFT_AND_CANCELLED;
        }
        events.publishEvent(new MeetingLeft(RoomKind.INVITATION_GROUP, groupId, viewer, remaining.size(), List.copyOf(remaining)));
        return Outcome.LEFT;
    }

    private void requireUpcoming(LocalDateTime meetingAt) {
        if (meetingAt == null || !meetingAt.isAfter(LocalDateTime.now(clock)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 지난 약속은 취소하거나 빠질 수 없어요.");
    }

    /** 올린 사람 + 참여자(참여 순). */
    private LinkedHashSet<Long> announcementMembers(long postId, Long ownerId) {
        var set = new LinkedHashSet<Long>();
        set.add(ownerId);
        var rows = new ArrayList<>(participations.findAllByPostId(postId));
        rows.sort(java.util.Comparator.comparing(p -> p.getId()));
        for (var p : rows) set.add(p.getMember().getId());
        return set;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "밥약을 찾을 수 없어요.");
    }
}
