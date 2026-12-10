package com.example.timetoeat.domain.invitation.group;

import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.friend.service.FriendDirectory;
import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.invitation.application.port.out.LoadInvitation;
import com.example.timetoeat.domain.invitation.application.port.out.PublishEventPort;
import com.example.timetoeat.domain.invitation.application.port.out.SaveInvitation;
import com.example.timetoeat.domain.invitation.application.service.InvitationSendLimit;
import com.example.timetoeat.domain.invitation.domain.Invitation;
import com.example.timetoeat.domain.invitation.domain.event.InvitationSentEvent;
import com.example.timetoeat.domain.invitation.exception.InvitationErrorCode;
import com.example.timetoeat.domain.invitation.group.GroupInvitationStore.Group;
import com.example.timetoeat.domain.notification.event.NotificationEvents;
import com.example.timetoeat.domain.participation.application.service.ParticipationInfoService;
import com.example.timetoeat.domain.post.application.service.MatchingPostService;
import com.example.timetoeat.domain.post.application.service.RecentMenuService;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.global.error.GlobalErrorCode;
import com.example.timetoeat.global.error.exception.CustomException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import com.example.timetoeat.global.event.AfterCommit;
import com.example.timetoeat.global.event.AfterCommit.NoTransaction;

/**
 * 그룹 초대(#399). 친구 2~5명에게 한 번에 보내고, 수락한 사람끼리 대기실 하나에서 약속을 정한다.
 *
 * 받은 사람마다 invitation 행이 하나씩 있다. 수락·거절·마감은 1:1 초대 코드를 그대로 쓴다.
 * 그룹은 OPEN(답 받는 중) → CONFIRMED(확정) 또는 CLOSED(끝남).
 * 확정 시점: 보낸 사람이 "지금 확정"을 누를 때, 모두 답했을 때, 응답 마감이 됐을 때.
 * 확정하는 순간 수락 상태인 사람이 대기실 명단이 되고, 남은 대기 초대는 EXPIRED 가 된다.
 * 수락한 사람이 없으면 CLOSED(NO_ACCEPT), 방은 만들지 않는다.
 *
 * 대기실 이름은 Socket 에서 invitation:g{groupId}. 결과는 confirmed_invitation_group_meeting 에 그룹마다 하나.
 * 잠금 순서는 그룹 행 → 초대 행({@link GroupInvitationStore}).
 */
@Slf4j
@Service
public class GroupInvitationService {
    public static final int MIN_INVITEES = 2, MAX_INVITEES = 5;

    private final GroupInvitationStore store;
    private final InvitationRepository invitations;
    private final LoadInvitation loadInvitation;
    private final SaveInvitation saveInvitation;
    private final PublishEventPort publish;
    private final FriendDirectory friends;
    private final ParticipationInfoService profiles;
    private final RecentMenuService menus;
    private final MatchingPostService socket;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final Duration responseTime;
    private final BlockQueryService blocks;

    public GroupInvitationService(GroupInvitationStore store, InvitationRepository invitations, LoadInvitation loadInvitation,
                                  SaveInvitation saveInvitation, PublishEventPort publish, FriendDirectory friends,
                                  ParticipationInfoService profiles, RecentMenuService menus, MatchingPostService socket,
                                  ApplicationEventPublisher events, Clock clock,
                                  @Value("${invitation.response-hours:24}") long responseHours,
                                  BlockQueryService blocks) {
        this.store = store;
        this.invitations = invitations;
        this.loadInvitation = loadInvitation;
        this.saveInvitation = saveInvitation;
        this.publish = publish;
        this.friends = friends;
        this.profiles = profiles;
        this.menus = menus;
        this.socket = socket;
        this.events = events;
        this.clock = clock;
        this.responseTime = Duration.ofHours(responseHours);
        this.blocks = blocks;
    }

    // ---------- 보내기

    /**
     * 그룹 초대를 보낸다. 같은 Idempotency-Key 로 다시 오면 같은 그룹 id 를 돌려준다(새로 보내지 않음).
     * 받는 사람 중 한 명이라도 이미 대기 중 초대가 있으면 아무것도 보내지 않는다(409 INVITATION_ALREADY_PENDING).
     */
    @Transactional
    public long send(MemberId inviter, List<Long> inviteeIds, String message, String idempotencyKey) {
        if (inviter == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (inviteeIds == null) throw new CustomException(InvitationErrorCode.GROUP_SIZE);
        var targets = new TreeSet<Long>();
        for (Long id : inviteeIds) {
            if (id == null || id <= 0 || id.equals(inviter.getId()))
                throw new CustomException(GlobalErrorCode.BAD_REQUEST, "초대할 회원이 올바르지 않습니다.");
            targets.add(id);
        }
        if (targets.size() != inviteeIds.size() || targets.size() < MIN_INVITEES || targets.size() > MAX_INVITEES)
            throw new CustomException(InvitationErrorCode.GROUP_SIZE);
        String key = idempotencyKey == null || idempotencyKey.isBlank() ? null : idempotencyKey.strip();
        if (key != null && key.length() > 64)
            throw new CustomException(GlobalErrorCode.BAD_REQUEST, "Idempotency-Key 는 64자 이하여야 합니다.");

        // 보낸 사람과 받는 사람 모두 잠근다. 같은 요청 재전송, 같은 친구에게 동시에 보내는 1:1·그룹 초대가 여기서 줄을 선다.
        var all = new ArrayList<Long>(targets);
        all.add(inviter.getId());
        invitations.lockMembersInIdOrder(all);
        if (key != null) {
            var again = store.findByIdempotencyKey(inviter.getId(), key);
            if (again.isPresent()) {
                var before = new TreeSet<Long>();
                store.members(again.get().id()).forEach(m -> before.add(m.inviteeId()));
                if (!before.equals(targets))
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "같은 요청 키로 다른 친구에게 보낼 수 없어요.");
                return again.get().id();
            }
        }
        // 친구 확인은 잠금 뒤에(1:1 전송과 같은 이유: 잠금 전 일반 조회는 옛 스냅숏을 만든다)
        var mine = friends.friendIdsOf(inviter.getId());
        if (!mine.containsAll(targets)) throw new CustomException(InvitationErrorCode.NOT_FRIEND);

        LocalDateTime now = LocalDateTime.now(clock);
        // 1:1 과 같은 확인(마감 지난 대기 초대 정리, 대기 중이면 409, 같은 친구 24시간 5번 넘으면 429)
        for (Long id : targets) InvitationSendLimit.check(loadInvitation, inviter, new MemberId(id), now);
        long groupId = store.insert(inviter.getId(), message, key, now, now.plus(responseTime));
        for (Long id : targets) {
            Invitation saved = saveInvitation.save(Invitation.withoutId(inviter, new MemberId(id), message, now, responseTime));
            store.addMember(groupId, saved.invitationId().id());
            publish.publishEvent(new InvitationSentEvent(saved)); // 받은 사람마다 초대 알림(1:1 과 같다)
        }
        return groupId;
    }

    // ---------- 1:1 초대 흐름에서 부르는 곳(InvitationCommandService)

    /** 초대가 그룹 소속이면 그룹 행을 잠근다. 수락·거절·취소 맨 앞에서 부른다(잠금 순서: 그룹 → 초대). */
    public Optional<Group> lockGroupOf(long invitationId) {
        return store.lockOfInvitation(invitationId);
    }

    /**
     * 수락 직전에 부른다(그룹 행을 잠근 뒤). 이미 수락한 사람 중 나와 차단 관계(어느 쪽이든)인 사람이 있으면
     * 409 INVITATION_GROUP_UNAVAILABLE. 공고 참여(참여자 중 차단 관계면 409)와 같은 원칙이다.
     * 누구와, 어느 쪽이 차단했는지는 말하지 않는다. 보낸 사람에게는 아무것도 알리지 않는다(그 사람 초대는 대기 그대로).
     * 보낼 때는 막지 않는다. 막으면 보낸 사람이 받는 사람끼리의 차단을 알게 된다.
     */
    public void requireNoBlockWithAccepted(Group group, long member) {
        var blocked = blocks.blockedEitherWay(member);
        if (blocked.isEmpty()) return;
        if (store.approvedInviteesLocked(group.id()).stream().anyMatch(blocked::contains))
            throw new CustomException(InvitationErrorCode.GROUP_UNAVAILABLE);
    }

    /**
     * 받은 사람이 답한 뒤(수락·거절) 또는 보낸 사람이 한 명 몫을 취소한 뒤.
     * 남은 대기 초대가 없으면 바로 확정(수락한 사람이 있을 때) 또는 종료한다.
     */
    public void afterAnswer(Group group) {
        if (!group.open()) return;
        LocalDateTime now = LocalDateTime.now(clock);
        if (store.livePending(group.id(), now) == 0) finish(group, now);
    }

    /**
     * 그룹 소속의 수락된 초대를 1:1 취소 주소로 취소한 경우.
     * 받은 사람: 그룹 대기실에서 나간다.
     * 보낸 사람: 확정 전이면 그 친구 한 명만 뺀다(그룹 전체 취소는 /groups/{id}/cancel). 확정 뒤에는 409.
     */
    public void leaveByInvitation(long viewer, Group group, long invitationId) {
        if (group.inviterId() != viewer) {
            leave(viewer, group);
            return;
        }
        if (!group.open())
            throw new ResponseStatusException(HttpStatus.CONFLICT, "확정된 그룹 초대는 그룹 화면에서 취소해 주세요.");
        if (store.moveInvitation(invitationId, "APPROVED", "CANCELLED") == 1) afterAnswer(group);
    }

    /**
     * 회원 탈퇴 정리(#399 리뷰 S1). 그룹 행을 잠그고 탈퇴하는 사람 몫을 정리한다. 결과가 저장된 그룹은 그대로 둔다.
     * 보낸 사람: 그룹 전체 취소(확정 뒤면 해산). 받은 사람: 내 초대(대기·수락)를 취소하고, 남은 답이 없으면 확정·종료,
     * 확정 뒤 남은 수락자가 없으면 해산.
     */
    @Transactional
    public void withdraw(long member, long groupId) {
        var group = store.lock(groupId).orElse(null);
        if (group == null || group.closed() || store.hasResult(groupId)) return;
        if (group.inviterId() == member) {
            leave(member, group);
            return;
        }
        var mine = store.invitationOf(groupId, member).orElse(null);
        if (mine == null) return;
        if (store.moveInvitation(mine, "PENDING", "CANCELLED") == 1) {
            afterAnswer(group);
            return;
        }
        leave(member, group);
    }

    /** 탈퇴 정리 대상: 보낸 사람이거나 대기·수락 상태로 들어 있는, 결과 없는 진행 중 그룹. */
    public List<Long> activeGroupsOf(long member) {
        return store.activeGroupsOf(member);
    }

    public boolean isGroupInvitation(long invitationId) {
        return store.groupOf(invitationId).isPresent();
    }

    // ---------- 보낸 사람

    /** 지금 확정(#399, 조기 확정). 수락한 사람이 한 명 이상이어야 한다. 이미 확정됐으면 그대로 204. */
    @Transactional
    public void confirm(long viewer, long groupId) {
        var group = store.lock(groupId).orElseThrow(GroupInvitationService::notFound);
        if (group.inviterId() != viewer) {
            if (isMember(group, viewer)) throw new CustomException(InvitationErrorCode.NOT_INVITER);
            throw notFound();
        }
        if (group.confirmed()) return;
        if (group.closed()) throw new CustomException(InvitationErrorCode.GROUP_CLOSED);
        if (store.count(groupId, "APPROVED") == 0) throw new CustomException(InvitationErrorCode.GROUP_NO_ACCEPT);
        finish(group, LocalDateTime.now(clock));
    }

    /** 그룹 전체 취소. 답 받는 중이면 모든 초대를 취소하고, 확정 뒤(결과 전)면 대기실을 해산한다. 끝난 그룹은 204. */
    @Transactional
    public void cancel(long viewer, long groupId) {
        var group = store.lock(groupId).orElseThrow(GroupInvitationService::notFound);
        if (group.inviterId() != viewer) {
            if (isMember(group, viewer)) throw new CustomException(InvitationErrorCode.NOT_INVITER);
            throw notFound();
        }
        if (group.closed()) return;
        if (group.confirmed()) {
            leave(viewer, group);
            return;
        }
        store.moveInvitations(groupId, "PENDING", "CANCELLED");
        store.moveInvitations(groupId, "APPROVED", "CANCELLED");
        store.setStatus(groupId, GroupInvitationStore.CLOSED, "CANCELLED", null);
    }

    // ---------- 대기실

    /**
     * 대기실 입장. 확정된 그룹의 명단(보낸 사람 + 수락한 사람)만. Socket 방을 준비한다.
     * 트랜잭션을 걸지 않는다. 걸면 Socket 응답(최대 4초)을 기다리는 동안 DB 연결을 붙잡는다. 공고·1:1 초대 입장과 같은 모양이다.
     */
    public void enter(Long viewer, long groupId) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var group = store.find(groupId).filter(GroupInvitationStore.Group::confirmed).orElseThrow(GroupInvitationService::notFound);
        var roster = store.roster(group);
        if (!roster.contains(viewer)) throw notFound();
        if (store.hasResult(groupId)) throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 확정된 초대입니다.");
        prepareRoom(groupId, roster);
        events.publishEvent(new NotificationEvents.RoomEntered(NotificationEvents.RoomKind.INVITATION_GROUP, groupId, viewer));
    }

    /** 대기실 나가기. 보낸 사람이 나가거나 남은 수락자가 없으면 해산. 결과가 저장된 뒤에는 409. 이미 나갔으면 204. */
    @Transactional
    public void leave(long viewer, long groupId) {
        var group = store.lock(groupId).orElseThrow(GroupInvitationService::notFound);
        if (group.inviterId() != viewer && !isMember(group, viewer)) throw notFound();
        leave(viewer, group);
    }

    private void leave(long viewer, Group group) {
        long groupId = group.id();
        if (store.hasResult(groupId)) throw new ResponseStatusException(HttpStatus.CONFLICT, "이미 확정된 밥약입니다.");
        if (group.closed()) return;
        boolean dissolve;
        if (group.inviterId() == viewer) {
            store.moveInvitations(groupId, "PENDING", "CANCELLED");
            store.moveInvitations(groupId, "APPROVED", "CANCELLED");
            dissolve = true;
        } else {
            var mine = store.invitationOf(groupId, viewer).orElseThrow(GroupInvitationService::notFound);
            if (store.moveInvitation(mine, "APPROVED", "CANCELLED") == 0) return; // 이미 나갔거나 수락 전
            if (group.open()) return; // 확정 전: 내 수락만 거둔다(방은 아직 없다)
            dissolve = store.count(groupId, "APPROVED") == 0;
        }
        if (dissolve) store.setStatus(groupId, GroupInvitationStore.CLOSED, "DISSOLVED", null);
        if (group.confirmed()) {
            boolean d = dissolve;
            AfterCommit.run(NoTransaction.RUN_NOW, () -> socket.leaveInvitationGroup(groupId, viewer, d));
        }
    }

    // ---------- 정리 작업

    /** 마감이 지난 답 받는 중 그룹을 확정 또는 종료. 스케줄러가 그룹마다 따로 부른다. */
    @Transactional
    public boolean finishIfDue(long groupId) {
        var group = store.lock(groupId).orElse(null);
        LocalDateTime now = LocalDateTime.now(clock);
        if (group == null || !group.open() || group.expiresAt().isAfter(now)) return false;
        finish(group, now);
        return true;
    }

    public List<Long> dueGroups(int limit) {
        return store.openDue(LocalDateTime.now(clock), limit);
    }

    // ---------- 내부

    /** 그룹 행을 잠근 상태에서만 부른다. */
    private void finish(Group group, LocalDateTime now) {
        long groupId = group.id();
        store.moveInvitations(groupId, "PENDING", "EXPIRED"); // 확정 뒤 늦은 답은 받지 않는다
        if (store.count(groupId, "APPROVED") == 0) {
            store.setStatus(groupId, GroupInvitationStore.CLOSED, "NO_ACCEPT", null);
            return;
        }
        store.setStatus(groupId, GroupInvitationStore.CONFIRMED, null, now);
        var roster = store.roster(group);
        // 받은 사람에게 "대기실이 열렸다"를 알린다(보낸 사람이 연 것으로 본다, #399 리뷰 N4)
        events.publishEvent(new NotificationEvents.RoomEntered(NotificationEvents.RoomKind.INVITATION_GROUP, groupId, group.inviterId()));
        // 방 준비는 커밋 뒤에, 실패해도 확정은 그대로(입장할 때 다시 준비한다)
        AfterCommit.run(NoTransaction.RUN_NOW, () -> {
            try {
                prepareRoom(groupId, roster);
            } catch (RuntimeException e) {
                log.warn("그룹 초대 {} 대기실 사전 준비 실패(입장 시 재시도): {}", groupId, e.getMessage());
            }
        });
    }

    private void prepareRoom(long groupId, List<Long> roster) {
        var members = new LinkedHashSet<MemberId>();
        roster.forEach(id -> members.add(new MemberId(id)));
        var people = profiles.getParticipations(members);
        var recent = menus.getRecentMenus(members);
        try {
            socket.ensureInvitationRoom("g" + groupId, people, recent);
        } catch (RuntimeException e) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "대기실 연결을 다시 시도해 주세요.", e);
        }
    }

    private boolean isMember(Group group, long viewer) {
        return store.invitationOf(group.id(), viewer).isPresent();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "초대를 찾을 수 없습니다.");
    }
}
