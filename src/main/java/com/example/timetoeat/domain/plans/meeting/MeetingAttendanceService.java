package com.example.timetoeat.domain.plans.meeting;

import com.example.timetoeat.domain.invitation.adap.out.persistence.InvitationRepository;
import com.example.timetoeat.domain.participation.adap.out.persistence.ParticipationRepository;
import com.example.timetoeat.domain.post.adap.out.persistence.PostRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/**
 * 약속 참석 확인(#345, E2E-18 3단계·E01·E02, E2E-31 4단계·E03).
 *
 * 본인 기록만 남긴다. 요청에는 대상 회원 칸이 없어 남의 참석을 대신 확인하거나 노쇼로 적을 수 없다.
 * 약속 시각부터 24시간 안에서 참석/못 갔어요를 남기고 바꿀 수 있다(잘못 누른 것을 스스로 고치는 길).
 * 취소된 약속, 아직 시각이 안 된 약속, 기간이 지난 약속은 409.
 *
 * 잠금은 쓰지 않는다. 사람마다 다른 줄이고 같은 사람의 재전송은 유일 키로 한 줄이 된다.
 * 취소·빠지기는 약속 시각 전에만 되고 참석 확인은 시각 뒤에만 되어 서로 겹치지 않는다.
 */
@Service
@RequiredArgsConstructor
public class MeetingAttendanceService {
    static final String ANNOUNCEMENT = "ANNOUNCEMENT";
    static final String INVITATION = "INVITATION";

    private final MeetingRepository meetings;
    private final ParticipationRepository participations;
    private final PostRepository posts;
    private final InvitationRepository invitations;
    private final ConfirmedInvitationRepository invitationResults;
    private final MeetingAttendanceRepository attendance;
    private final Clock clock;

    /** myAttendance: ATTENDED | ABSENT. completion: AttendancePolicy.Completion. */
    public record Result(String myAttendance, String completion, int attendedCount) {}

    @Transactional
    public Result confirmAnnouncement(Long viewer, long postId, boolean attended) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var meeting = meetings.findById(postId).orElseThrow(MeetingAttendanceService::notFound);
        var post = posts.findById(postId).orElseThrow(MeetingAttendanceService::notFound);
        var members = new LinkedHashSet<Long>();
        members.add(post.getMember().getId());
        for (var p : participations.findAllByPostId(postId)) members.add(p.getMember().getId());
        if (!members.contains(viewer)) throw notFound();
        return confirm(ANNOUNCEMENT, postId, viewer, attended, meeting.isCancelled(), post.getMeetingAt(), members);
    }

    @Transactional
    public Result confirmInvitation(Long viewer, long invitationId, boolean attended) {
        if (viewer == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        var inv = invitations.findById(invitationId)
                .filter(i -> i.getInviter().getId().equals(viewer) || i.getInvitee().getId().equals(viewer))
                .orElseThrow(MeetingAttendanceService::notFound);
        var meeting = invitationResults.findById(invitationId).orElseThrow(MeetingAttendanceService::notFound);
        var members = List.of(inv.getInviter().getId(), inv.getInvitee().getId());
        return confirm(INVITATION, invitationId, viewer, attended, meeting.isCancelled(), meeting.getMeetingAt(), members);
    }

    private Result confirm(String kind, long id, long viewer, boolean attended, boolean cancelled,
                           LocalDateTime meetingAt, java.util.Collection<Long> members) {
        var now = LocalDateTime.now(clock);
        if (cancelled) throw new ResponseStatusException(HttpStatus.CONFLICT, "취소된 약속은 참석을 확인할 수 없어요.");
        if (now.isBefore(meetingAt))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "약속 시간이 되면 참석을 확인할 수 있어요.");
        if (now.isAfter(AttendancePolicy.deadline(meetingAt)))
            throw new ResponseStatusException(HttpStatus.CONFLICT, "참석 확인 기간(약속 뒤 24시간)이 지났어요.");
        attendance.upsert(kind, id, viewer, attended, now);
        Map<Long, Boolean> records = records(kind, List.of(id)).getOrDefault(id, Map.of());
        int count = AttendancePolicy.attendedCount(records, members);
        return new Result(attended ? "ATTENDED" : "ABSENT",
                AttendancePolicy.completion(false, meetingAt, now, count).name(), count);
    }

    /** 약속 id → (회원 id → 참석 여부). 목록·상세가 한 번에 읽는다. */
    Map<Long, Map<Long, Boolean>> records(String kind, java.util.Collection<Long> ids) {
        var out = new HashMap<Long, Map<Long, Boolean>>();
        if (ids.isEmpty()) return out;
        for (var a : attendance.findByKindAndMeetingIdIn(kind, ids))
            out.computeIfAbsent(a.getMeetingId(), k -> new HashMap<>()).put(a.getMemberId(), a.isAttended());
        return out;
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "밥약을 찾을 수 없어요.");
    }
}
