package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.block.service.BlockQueryService;
import com.example.timetoeat.domain.invitation.application.port.out.LoadInvitation;
import com.example.timetoeat.domain.invitation.domain.InvitationStatus;
import com.example.timetoeat.domain.invitation.domain.vo.InvitationId;
import com.example.timetoeat.domain.invitation.group.GroupInvitationStore;
import com.example.timetoeat.domain.notification.entity.NotificationType;
import com.example.timetoeat.domain.notification.service.MemberNames;
import com.example.timetoeat.domain.notification.service.NotificationCommandService;
import com.example.timetoeat.domain.participation.application.port.out.LoadParticipation;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import com.example.timetoeat.domain.post.domain.vo.member.MemberId;
import com.example.timetoeat.domain.post.domain.vo.post.PostId;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;

/**
 * 대기실 재촉 알림. 대기실에 있는 사람이 아직 준비하지 않은 친구에게 "기다리고 있어요" 알림을 보낸다.
 * 누가 아직 안 왔는지는 Socket 방 상태(준비 여부)를 보는 화면이 고른다. 서버는 받는 사람이 같은 대기실 명단인지,
 * 대기실이 아직 열려 있는지(확정·취소 전), 서로 차단하지 않았는지만 본다.
 * 같은 대기실의 같은 사람에게는 누가 보내든 {@link #COOLDOWN} 에 한 번만 간다. 여럿이 한꺼번에 눌러도 알림이 쏟아지지 않게 한다.
 */
@Service
@RequiredArgsConstructor
public class WaitingNudgeService {

    /** 같은 사람에게 다시 보낼 수 있을 때까지. 대기실 단계 시간(몇 분)보다 짧고, 알림이 귀찮지 않을 만큼 길게. */
    static final Duration COOLDOWN = Duration.ofMinutes(5);
    /** 한 번에 고를 수 있는 사람 수. 그룹 대기실 최대 인원보다 넉넉하다. */
    static final int MAX_TARGETS = 10;

    public enum Kind {
        ANNOUNCEMENT("A", "/announcement/waiting/"),
        INVITATION("I", "/invitation/waiting/"),
        GROUP("G", "/invitation/waiting/g");

        final String code;
        final String path;

        Kind(String code, String path) {
            this.code = code;
            this.path = path;
        }

        static Kind parse(String raw) {
            return switch (raw == null ? "" : raw) {
                case "announcement" -> ANNOUNCEMENT;
                case "invitation" -> INVITATION;
                case "group" -> GROUP;
                default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            };
        }
    }

    /** sent: 이번에 알림을 보낸 사람 수. waiting: 방금 알림을 받아 이번엔 건너뛴 사람 수. */
    public record Result(int sent, int waiting) {}

    private final PostRepository posts;
    private final LoadParticipation participants;
    private final LoadInvitation invitations;
    private final ConfirmedInvitationRepository invitationResults;
    private final GroupInvitationStore groups;
    private final BlockQueryService blocks;
    private final NotificationCommandService notifications;
    private final MemberNames names;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    public Result nudge(Long viewer, String rawKind, long roomId, Collection<Long> targets) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        Kind kind = Kind.parse(rawKind);
        List<Long> roster = openRoster(kind, roomId);
        if (!roster.contains(viewer)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        if (targets == null || targets.isEmpty() || targets.size() > MAX_TARGETS)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "알림을 보낼 친구를 골라 주세요.");
        var chosen = new LinkedHashSet<Long>(targets);
        chosen.remove(viewer);
        chosen.retainAll(roster);
        chosen.removeIf(t -> blocks.isBlockedEitherWay(viewer, t));
        if (chosen.isEmpty())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "알림을 보낼 친구가 없어요.");

        LocalDateTime now = LocalDateTime.now(clock);
        long bucket = now.toEpochSecond(ZoneOffset.UTC) / COOLDOWN.toSeconds();
        String who = names.of(viewer);
        String url = kind.path + roomId;
        int sent = 0, waiting = 0;
        for (Long target : chosen) {
            String prefix = "WAITING_NUDGE:" + kind.code + ":" + roomId + ":" + target + ":";
            if (recentlyNudged(prefix, now)) {
                waiting++;
                continue;
            }
            notifications.notify(target, NotificationType.WAITING_NUDGE,
                    "친구가 대기실에서 기다리고 있어요",
                    who + "님이 기다리고 있어요. 대기실에 들어와 함께 정해요.",
                    url, prefix + bucket + ":" + viewer); // 끝은 보낸 사람(탈퇴하면 이 키로 지운다)
            sent++;
        }
        return new Result(sent, waiting);
    }

    /** 받는 사람·대기실이 같은 알림이 쿨다운 안에 있었는지. dedup_key 유니크 색인의 앞부분만 읽는다. */
    private boolean recentlyNudged(String prefix, LocalDateTime now) {
        // WAITING_NUDGE 의 _ 는 LIKE 에서 아무 글자 하나라 그대로 두면 색인 범위가 넓어진다. ! 로 이스케이프한다
        String like = prefix.replace("!", "!!").replace("_", "!_").replace("%", "!%") + "%";
        Long n = jdbc.queryForObject("select count(*) from notification where dedup_key like ? escape '!' and created_at > ?",
                Long.class, like, now.minus(COOLDOWN));
        return n != null && n > 0;
    }

    /** 아직 열린(확정·취소 전) 대기실의 명단. 없거나 닫혔으면 404. */
    private List<Long> openRoster(Kind kind, long id) {
        return switch (kind) {
            case ANNOUNCEMENT -> {
                var post = posts.findWaitingRoomsAmong(List.of(id)).stream().findFirst()
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
                var members = new LinkedHashSet<Long>();
                members.add(post.getMember().getId());
                participants.getParticipationByPostId(PostId.of(id)).getMemberIds().stream()
                        .map(MemberId::getId).forEach(members::add);
                yield List.copyOf(members);
            }
            case INVITATION -> {
                if (groups.groupOf(id).isPresent() || invitationResults.existsById(id))
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                var invitation = invitations.findById(new InvitationId(id))
                        .filter(i -> i.status() == InvitationStatus.APPROVED)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
                yield List.of(invitation.inviterId().getId(), invitation.inviteeId().getId());
            }
            case GROUP -> {
                var group = groups.find(id).filter(GroupInvitationStore.Group::confirmed)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
                if (groups.hasResult(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                yield groups.roster(group);
            }
        };
    }
}
