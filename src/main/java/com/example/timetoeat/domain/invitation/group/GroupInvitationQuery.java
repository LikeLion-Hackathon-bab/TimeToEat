package com.example.timetoeat.domain.invitation.group;

import com.example.timetoeat.domain.member.repository.MemberJpaRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;

/** 그룹 초대 조회(#399). 보낸 사람과 그룹 안 받은 사람만 본다. 그 밖은 404. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class GroupInvitationQuery {
    private final GroupInvitationStore store;
    private final MemberJpaRepository members;
    private final Clock clock;

    /**
     * status: OPEN | CONFIRMED | CLOSED. closeReason: CANCELLED | NO_ACCEPT | DISSOLVED (CLOSED 일 때).
     * 마감이 지났는데 정리 전인 OPEN 은 그대로 OPEN 으로 주고 deadlinePassed=true 로 알린다(1분 안에 정리된다).
     * role: SENT(보낸 사람) | RECEIVED. myInvitationId: 받은 사람이면 내 초대 id(수락·거절에 쓴다).
     * roomId: Socket 방 이름의 뒷부분("g12"). 대기실 주소에 쓴다.
     */
    public record Detail(long groupId, String role, Long inviterId, String inviterName, String inviterProfileImageUrl,
                         String message, String status, String closeReason, LocalDateTime createdAt, LocalDateTime expiresAt,
                         boolean deadlinePassed, LocalDateTime confirmedAt, boolean hasMeeting, String roomId,
                         Long myInvitationId, List<Member> members, boolean meetingCancelled) {}

    /** 받은 사람 한 명. status 는 초대 상태(마감 지난 대기는 EXPIRED). */
    public record Member(long invitationId, long memberId, String name, String profileImageUrl, String status) {}

    public Detail detail(long viewer, long groupId) {
        var group = store.find(groupId).orElseThrow(GroupInvitationQuery::notFound);
        var list = store.members(groupId);
        boolean sender = group.inviterId() == viewer;
        var mine = list.stream().filter(m -> m.inviteeId() == viewer).findFirst();
        if (!sender && mine.isEmpty()) throw notFound();
        LocalDateTime now = LocalDateTime.now(clock);
        var inviter = members.findById(group.inviterId()).orElse(null);
        var people = list.stream().map(m -> new Member(m.invitationId(), m.inviteeId(), m.name(), m.profileImageUrl(),
                "PENDING".equals(m.status()) && m.expiresAt() != null && !now.isBefore(m.expiresAt()) ? "EXPIRED" : m.status())).toList();
        return new Detail(groupId, sender ? "SENT" : "RECEIVED", group.inviterId(),
                inviter == null ? null : inviter.getUsername(), inviter == null ? null : inviter.getProfileImageUrl(),
                group.message(), group.status(), group.closeReason(), group.createdAt(), group.expiresAt(),
                group.open() && !now.isBefore(group.expiresAt()), group.confirmedAt(), store.hasResult(groupId),
                "g" + groupId, mine.map(GroupInvitationStore.Member::invitationId).orElse(null), people,
                store.result(groupId).map(GroupInvitationStore.Result::cancelled).orElse(false)); // #441
    }

    public List<Long> rooms(long viewer) {
        return store.openRooms(viewer);
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다.");
    }
}
